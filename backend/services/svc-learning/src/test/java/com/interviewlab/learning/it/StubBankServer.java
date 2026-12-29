package com.interviewlab.learning.it;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.interviewlab.api.contract.dto.QuestionBriefDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.api.contract.dto.RouteSnapDTO;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import com.interviewlab.api.contract.dto.PositionSnapDTO;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HTTP 级 svc-bank internal 桩（06 §3「WireMock 或本机等效」的本机等效实现）：
 * JDK 内置 HttpServer（零新增依赖，离线可用），svc-learning IT 经
 * {@code spring.cloud.openfeign.client.config.bankInternalClient.url} 指向本桩——
 * 走<b>真实 Feign HTTP 栈</b>（请求构造/envelope JSON 反序列化），与 @MockBean 的
 * 接口级隔离相比保真度更高。降级模拟：degraded 模式下全部 /internal/bank/**
 * 返回 HTTP 503 + G5301 envelope（Feign 抛异常 → 网关 catch → 503 G5301，与生产
 * 降级链路一致；服务未启用 circuitbreaker，fallbackFactory 不在链路上，见报告）。
 *
 * <p>与 WireMock 的差异（如实记录）：无请求录制/回放、无代理与匹配优先级；
 * 进程内单端口、随用随弃，仅覆盖本服务消费的 6 个 internal 路径。</p>
 */
public final class StubBankServer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpServer server;
    private final int port;

    private final Map<Long, QuestionSnapDTO> snaps = new ConcurrentHashMap<>();
    private final Map<Long, QuestionBriefDTO> briefs = new ConcurrentHashMap<>();
    private final Map<Long, RouteSnapDTO> routes = new ConcurrentHashMap<>();
    private final List<PositionSnapDTO> positions = new ArrayList<>();
    private volatile boolean degraded = false;

    private StubBankServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("stub bank server 启动失败", e);
        }
        server.createContext("/internal/bank/routes/batch", this::handleRoutesBatch);
        server.createContext("/internal/bank/positions", this::handlePositions);
        server.createContext("/internal/bank/questions/briefs", this::handleBriefs);
        server.createContext("/internal/bank/questions/batch", this::handleQuestionsBatch);
        server.createContext("/internal/bank/questions/sample", this::handleSample);
        server.start();
        port = server.getAddress().getPort();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
    }

    public static StubBankServer start() {
        return new StubBankServer();
    }

    public int port() {
        return port;
    }

    /** 用例间复位（清空供数 + 关闭降级）。 */
    public synchronized void reset() {
        snaps.clear();
        briefs.clear();
        routes.clear();
        positions.clear();
        degraded = false;
    }

    public void putSnap(QuestionSnapDTO dto) {
        snaps.put(dto.id(), dto);
    }

    public void putSnapAll(QuestionSnapDTO... items) {
        for (QuestionSnapDTO dto : items) {
            putSnap(dto);
        }
    }

    public void putBrief(QuestionBriefDTO dto) {
        briefs.put(dto.id(), dto);
    }

    public void putBriefAll(QuestionBriefDTO... items) {
        for (QuestionBriefDTO dto : items) {
            putBrief(dto);
        }
    }

    public void putRoute(RouteSnapDTO dto) {
        routes.put(dto.id(), dto);
    }

    public void setPositions(PositionSnapDTO... items) {
        synchronized (positions) {
            positions.clear();
            positions.addAll(List.of(items));
        }
    }

    /** 降级开关：true 时全部 internal 路径 503 + G5301 envelope。 */
    public void setDegraded(boolean value) {
        this.degraded = value;
    }

    // ---- handlers ----

    private void handleRoutesBatch(HttpExchange exchange) throws IOException {
        if (rejectIfDegraded(exchange)) {
            return;
        }
        String ids = queryParam(exchange, "ids");
        List<RouteSnapDTO> data = new ArrayList<>();
        for (String token : ids.split(",")) {
            try {
                RouteSnapDTO route = routes.get(Long.parseLong(token.trim()));
                if (route != null) {
                    data.add(route);
                }
            } catch (NumberFormatException ignored) {
                // 非法 id 跳过（缺失即不返回）
            }
        }
        respond(exchange, 200, Result.ok(data));
    }

    private void handlePositions(HttpExchange exchange) throws IOException {
        if (rejectIfDegraded(exchange)) {
            return;
        }
        synchronized (positions) {
            respond(exchange, 200, Result.ok(new ArrayList<>(positions)));
        }
    }

    private void handleBriefs(HttpExchange exchange) throws IOException {
        if (rejectIfDegraded(exchange)) {
            return;
        }
        String position = queryParam(exchange, "position");
        String category = queryParam(exchange, "category");
        int page = Integer.parseInt(defaultIfBlank(queryParam(exchange, "page"), "1"));
        int size = Integer.parseInt(defaultIfBlank(queryParam(exchange, "size"), "20"));
        // 上架题过滤先于分页（position/category 与 B4 同语义；category=categorySlug）
        List<QuestionBriefDTO> filtered = new ArrayList<>();
        for (QuestionBriefDTO brief : briefs.values()) {
            if (position != null && !position.isBlank() && !position.equals(brief.positionCode())) {
                continue;
            }
            if (category != null && !category.isBlank() && !category.equals(brief.categorySlug())) {
                continue;
            }
            filtered.add(brief);
        }
        filtered.sort((a, b) -> Long.compare(a.id(), b.id()));
        int from = (int) Math.min((long) (page - 1) * size, filtered.size());
        int to = Math.min(from + size, filtered.size());
        respond(exchange, 200, Result.ok(PageVO.of(filtered.subList(from, to), filtered.size(),
                new com.interviewlab.common.web.PageReq(page, size))));
    }

    private void handleQuestionsBatch(HttpExchange exchange) throws IOException {
        if (rejectIfDegraded(exchange)) {
            return;
        }
        String ids = queryParam(exchange, "ids");
        List<QuestionSnapDTO> data = new ArrayList<>();
        for (String token : ids.split(",")) {
            try {
                QuestionSnapDTO snap = snaps.get(Long.parseLong(token.trim()));
                if (snap != null) {
                    data.add(snap);
                }
            } catch (NumberFormatException ignored) {
                // 非法 id 跳过
            }
        }
        respond(exchange, 200, Result.ok(data));
    }

    private void handleSample(HttpExchange exchange) throws IOException {
        if (rejectIfDegraded(exchange)) {
            return;
        }
        String position = queryParam(exchange, "position");
        String categoryId = queryParam(exchange, "categoryId");
        String difficulty = queryParam(exchange, "difficulty");
        int count = Integer.parseInt(defaultIfBlank(queryParam(exchange, "count"), "0"));
        // 语义化过滤（快照表固定可用，模拟 bank B32 随机抽样）
        List<QuestionSnapDTO> hits = new ArrayList<>();
        for (QuestionSnapDTO snap : snaps.values()) {
            if (position != null && !position.isBlank() && !position.equals(snap.positionCode())) {
                continue;
            }
            if (categoryId != null && !categoryId.isBlank()
                    && !Long.toString(snap.categoryId() == null ? -1L : snap.categoryId()).equals(categoryId)) {
                continue;
            }
            if (difficulty != null && !difficulty.isBlank()
                    && !Integer.toString(snap.difficulty() == null ? -1 : snap.difficulty()).equals(difficulty)) {
                continue;
            }
            hits.add(snap);
        }
        java.util.Collections.shuffle(hits, new java.util.Random(42));
        List<QuestionSnapDTO> sampled = hits.subList(0, Math.min(count, hits.size()));
        boolean shortResult = sampled.size() < count;
        respondRaw(exchange, 200, MAPPER.writeValueAsString(
                com.interviewlab.api.contract.dto.QuestionSampleResult.ok(sampled, shortResult)));
    }

    private boolean rejectIfDegraded(HttpExchange exchange) throws IOException {
        if (degraded) {
            respond(exchange, 503, Result.fail(ErrorCode.G5301));
            return true;
        }
        return false;
    }

    private static String queryParam(HttpExchange exchange, String name) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && name.equals(pair.substring(0, eq))) {
                // rawQuery 是 URL 编码形态（Feign 会把逗号编码为 %2C），必须解码后再按语义切分
                return java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static void respond(HttpExchange exchange, int status, Object body) throws IOException {
        respondRaw(exchange, status, MAPPER.writeValueAsString(body));
    }

    private static void respondRaw(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
