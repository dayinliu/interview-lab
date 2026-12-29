package com.interviewlab.exam.it;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.interviewlab.api.contract.dto.PositionSnapDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HTTP 级 svc-bank internal 桩（06 §3「WireMock 或本机等效」的本机等效实现，
 * 与 svc-learning it/StubBankServer 同构）：JDK 内置 HttpServer（零新增依赖），
 * svc-exam IT 经 {@code spring.cloud.openfeign.client.config.bankInternalClient.url}
 * 指向本桩——走<b>真实 Feign HTTP 栈</b>（B32 组卷抽样含 short 标志、positions 实时岗位）。
 * 降级模拟：degraded 模式下全部 internal 路径 503 + G5301 envelope（Feign 抛异常 →
 * 组卷/岗位解析 fail-fast → 503 G5301，与生产降级链路一致）。
 */
public final class StubBankServer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpServer server;
    private final int port;

    private final Map<Long, QuestionSnapDTO> snaps = new ConcurrentHashMap<>();
    private final List<PositionSnapDTO> positions = new ArrayList<>();
    private volatile boolean degraded = false;

    private StubBankServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("stub bank server 启动失败", e);
        }
        server.createContext("/internal/bank/questions/sample", this::handleSample);
        server.createContext("/internal/bank/questions/batch", this::handleQuestionsBatch);
        server.createContext("/internal/bank/positions", this::handlePositions);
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

    /** 用例间复位。 */
    public synchronized void reset() {
        snaps.clear();
        positions.clear();
        degraded = false;
    }

    public void putSnap(QuestionSnapDTO dto) {
        snaps.put(dto.id(), dto);
    }

    public void putSnapAll(QuestionSnapDTO... items) {
        for (QuestionSnapDTO dto : items) {
            snaps.put(dto.id(), dto);
        }
    }

    public void setPositions(PositionSnapDTO... items) {
        synchronized (positions) {
            positions.clear();
            positions.addAll(List.of(items));
        }
    }

    public void setDegraded(boolean value) {
        this.degraded = value;
    }

    // ---- handlers ----

    private void handleSample(HttpExchange exchange) throws IOException {
        if (rejectIfDegraded(exchange)) {
            return;
        }
        String position = queryParam(exchange, "position");
        String categoryId = queryParam(exchange, "categoryId");
        String difficulty = queryParam(exchange, "difficulty");
        int count = Integer.parseInt(defaultIfBlank(queryParam(exchange, "count"), "0"));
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
        respondRaw(exchange, 200, MAPPER.writeValueAsString(
                com.interviewlab.api.contract.dto.QuestionSampleResult.ok(sampled, sampled.size() < count)));
    }

    private void handlePositions(HttpExchange exchange) throws IOException {
        if (rejectIfDegraded(exchange)) {
            return;
        }
        synchronized (positions) {
            respond(exchange, 200, Result.ok(new ArrayList<>(positions)));
        }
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
