package com.interviewlab.ai.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * svc-ai L2 集成测试基座（06 §3，v2t_ai 测试库 + scratch MySQL 3307/Redis 6379 db4）。
 *
 * <p>身份模拟：02 §4 服务只信任网关透传头——按网关行为注入 X-User-Id/X-User-Name/
 * X-User-Role 头；匿名场景不带头。经网关的 Bearer 真链路由 E2E 验证。</p>
 *
 * <p>DeepSeek 桩（06 §3「svc-ai 的 IT 桩 DeepSeek」）：内嵌 JDK HttpServer 模拟
 * OpenAI /chat/completions 形制（SSE 分块/usage/500/挂起四模式），随机端口经
 * @DynamicPropertySource 注入 v2.ai.upstream.base-url——真实可配置模型适配的
 * 端到端验证（HTTP/SSE 解析/超时/熔断全部走真实 DeepSeekClient）。</p>
 */
public abstract class AiITSupport {

    static final ObjectMapper MAPPER = new ObjectMapper();

    static final long ADMIN_ID = 9L;

    /** 响应（语义化 HTTP 状态 + envelope），契约断言载体。 */
    record Resp(int status, JsonNode body, HttpHeaders headers) {
        int code() {
            return body.path("code").asInt(-1);
        }

        String codeText() {
            return body.path("code").asText();
        }

        JsonNode data() {
            return body.get("data");
        }

        String retryAfter() {
            return headers == null ? null : headers.getFirst("Retry-After");
        }
    }

    static RestTemplate buildClient() {
        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(java.net.http.HttpClient.newHttpClient());
        RestTemplate rest = new RestTemplate(factory);
        rest.setErrorHandler(new org.springframework.web.client.ResponseErrorHandler() {
            @Override
            public boolean hasError(org.springframework.http.client.ClientHttpResponse response) {
                return false;
            }

            @Override
            public void handleError(org.springframework.http.client.ClientHttpResponse response) {
                // no-op：由断言核验语义化状态码
            }
        });
        return rest;
    }

    static HttpHeaders anon() {
        return new HttpHeaders();
    }

    /** 网关透传头模拟：USER 档。 */
    static HttpHeaders user(long id) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(id));
        headers.set("X-User-Name", "user-" + id);
        headers.set("X-User-Role", "USER");
        return headers;
    }

    /** 网关透传头模拟：ADMIN 档（/admin/** RoleCheck 通过后的服务端视角）。 */
    static HttpHeaders admin() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(ADMIN_ID));
        headers.set("X-User-Name", "admin");
        headers.set("X-User-Role", "ADMIN");
        return headers;
    }

    static Resp get(RestTemplate rest, int port, String path, HttpHeaders headers) {
        ResponseEntity<String> response = rest.exchange(url(port, path), HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        return toResp(response);
    }

    static Resp send(RestTemplate rest, int port, String method, String path,
                     HttpHeaders headers, Object body) {
        HttpHeaders merged = new HttpHeaders();
        merged.addAll(headers);
        merged.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange(url(port, path),
                HttpMethod.valueOf(method), new HttpEntity<>(body, merged), String.class);
        return toResp(response);
    }

    private static java.net.URI url(int port, String path) {
        return java.net.URI.create("http://127.0.0.1:" + port + path);
    }

    private static Resp toResp(ResponseEntity<String> response) {
        try {
            return new Resp(response.getStatusCode().value(),
                    MAPPER.readTree(response.getBody() == null ? "{}" : response.getBody()),
                    response.getHeaders());
        } catch (Exception e) {
            throw new IllegalStateException("envelope 解析失败: " + response.getBody(), e);
        }
    }

    // ==================== SSE 读取（I7/I9/I10 流式端点） ====================

    /** SSE 事件（name + data 行序列）。 */
    record SseEvent(String event, List<String> dataLines) {
        String firstData() {
            return dataLines.isEmpty() ? "" : String.join("", dataLines);
        }
    }

    /**
     * POST SSE 流并读取全部事件直到 done/error（无事件超时 30s）。
     * 真实 HTTP 链路（非 MockMvc）：验证 text/event-stream 形制与 05 §3 事件契约。
     */
    static List<SseEvent> postSse(int port, String path, HttpHeaders headers, Object body)
            throws IOException, InterruptedException {
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        HttpHeaders merged = new HttpHeaders();
        merged.addAll(headers);
        merged.setContentType(MediaType.APPLICATION_JSON);
        java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder()
                .uri(url(port, path))
                .header("Content-Type", "application/json")
                // 开流前错误以 application/json envelope 返回（05 §3）：Accept 必须同时
                // 接受两种类型，否则 HttpMediaTypeNotAcceptable 会吞掉错误体
                .header("Accept", "text/event-stream, application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                        MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                .timeout(java.time.Duration.ofSeconds(30));
        // 网关透传头模拟（02 §4）：X-User-Id 等身份头必须真正发出
        merged.forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
        java.net.http.HttpRequest request = builder.build();
        java.net.http.HttpResponse<InputStream> response =
                client.send(request, java.net.http.HttpResponse.BodyHandlers.ofInputStream());
        List<SseEvent> events = new ArrayList<>();
        try (InputStream in = response.body()) {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            String currentEvent = null;
            List<String> currentData = new ArrayList<>();
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("event:")) {
                    if (currentEvent != null) {
                        events.add(new SseEvent(currentEvent, currentData));
                        currentData = new ArrayList<>();
                    }
                    currentEvent = line.substring("event:".length()).trim();
                } else if (line.startsWith("data:")) {
                    currentData.add(line.substring("data:".length()).trim());
                } else if (line.startsWith(":")) {
                    // 心跳注释行 : ping（05 §3）——记录但不作为事件
                }
            }
            if (currentEvent != null) {
                events.add(new SseEvent(currentEvent, currentData));
            }
        }
        return events;
    }

    // ==================== DeepSeek 桩服务 ====================

    /**
     * OpenAI 兼容上游桩：mode 切换行为，requests 记录请求数（熔断断言用）。
     */
    static final class StubUpstreamServer {

        enum Mode {
            /** SSE 双 delta + usage + [DONE]。 */
            STREAM,
            /** 单 delta 携带评分 JSON（I12 模型评分主路径）。 */
            SCORE,
            /** 同步 JSON（I8 complete 路径 / 评分）。 */
            SYNC,
            /** HTTP 500。 */
            FAIL_500,
            /** 挂起 3s（超时/熔断演练）。 */
            HANG,
            /** SSE 双 delta ① 点评 ② 问题：标记（I10 应答协议）。 */
            REPLY,
            /** 静默断流：发完响应头+1 delta 后既不发数据也不关连接（readLine 阻塞，watchdog 演练）。 */
            STALL
        }

        private HttpServer server;
        private int port;
        volatile Mode mode = Mode.STREAM;
        final java.util.concurrent.atomic.AtomicInteger requests =
                new java.util.concurrent.atomic.AtomicInteger();

        int start() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            port = server.getAddress().getPort();
            server.createContext("/chat/completions", this::handle);
            server.setExecutor(Executors.newFixedThreadPool(4));
            server.start();
            return port;
        }

        void stop() {
            if (server != null) {
                server.stop(0);
            }
        }

        int requestCount() {
            return requests.get();
        }

        private void handle(HttpExchange exchange) throws IOException {
            requests.incrementAndGet();
            byte[] body = exchange.getRequestBody().readAllBytes();
            boolean streamRequested = new String(body, StandardCharsets.UTF_8)
                    .contains("\"stream\":true");
            Mode current = mode;
            if (current == Mode.FAIL_500) {
                byte[] payload = "{\"error\":\"stub failure\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(500, payload.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(payload);
                }
                return;
            }
            if (current == Mode.HANG) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.sendResponseHeaders(500, -1);
                return;
            }
            if (current == Mode.STALL) {
                // 静默断流（rev-arch F4 演练）：响应头 + 一个 delta 后不再发数据、
                // 也不关闭连接——客户端 readLine 永久阻塞，只能靠 watchdog 关流释放
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                OutputStream out = exchange.getResponseBody();
                out.write(("data: {\"choices\":[{\"delta\":{\"content\":\"起\"}}]}\n\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return; // 不显式关流（连接随 server.stop 或客户端断开而终止）
            }
            if (!streamRequested) {
                // 同步调用（stream=false）：评分模式输出评分 JSON，其余输出普通回答
                writeJson(exchange, syncBody(current == Mode.SCORE ? scoringJson() : "同步回答内容"));
                return;
            }
            if (current == Mode.REPLY) {
                writeSse(exchange, List.of(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"点评：回答到位。\\n问题：树化的触发条件？\"}}]}",
                        "data: {\"choices\":[{\"delta\":{}}],\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":40}}",
                        "data: [DONE]"));
                return;
            }
            // STREAM（含 SCORE 请求误走流式的兜底）：双 delta + usage + [DONE]
            writeSse(exchange, List.of(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Hash\"}}]}",
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Map 底层是数组\"}}]}",
                    "data: {\"choices\":[{\"delta\":{}}],\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":40}}",
                    "data: [DONE]"));
        }

        private static String syncBody(String content) {
            return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
                    + com.fasterxml.jackson.databind.node.TextNode.valueOf(content).toString()
                    + "}}],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":50}}";
        }

        /** 模型评分 JSON（I12 四维，与 04 §3.5 scores 形制一致）。 */
        static String scoringJson() {
            return "{\"dimensions\":["
                    + "{\"name\":\"知识深度\",\"score\":88,\"comment\":\"核心参数理解准确\"},"
                    + "{\"name\":\"表达结构\",\"score\":76,\"comment\":\"条理清晰可分点\"},"
                    + "{\"name\":\"技术广度\",\"score\":72,\"comment\":\"关联到树化与并发\"},"
                    + "{\"name\":\"问题解决\",\"score\":81,\"comment\":\"有实例支撑\"}],"
                    + "\"overall\":80,\"summary\":\"整体表现良好，建议补充实践案例。\"}";
        }

        private static void writeSse(HttpExchange exchange, List<String> lines) throws IOException {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (String line : lines) {
                    out.write((line + "\n\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    try {
                        Thread.sleep(30);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }

        private static void writeJson(HttpExchange exchange, String json) throws IOException {
            byte[] payload = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        }
    }

    /** Redis db4 复位（仅本服务前缀 v2:ai:*，不触碰他人分区；06 §3 零残留约定）。 */
    static void resetAiRedisKeys(StringRedisTemplate redis) {
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions()
                .match("v2:ai:*").count(500).build())) {
            List<String> keys = new ArrayList<>();
            while (cursor.hasNext()) {
                keys.add(cursor.next());
            }
            if (!keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }
}
