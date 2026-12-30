package com.interviewlab.ai.integration;

import com.interviewlab.ai.config.AiServiceProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 主/备上游（Gemini 优先 + DeepSeek 自动回退）单测：
 * 覆盖主上游成功、主上游 429/500 自动回退（同步与流式）、流式已出首包后不重复回退、
 * 客户端中断不回退、api-key-file 密钥文件读取以及仅备用上游可用场景。
 */
class DeepSeekClientFailoverTest {

    private HttpServer primaryServer;
    private HttpServer fallbackServer;
    private final AtomicInteger primaryCalls = new AtomicInteger();
    private final AtomicInteger fallbackCalls = new AtomicInteger();
    private final AtomicReference<String> primaryMode = new AtomicReference<>("OK");
    private final AtomicReference<String> primaryAuthHeader = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        primaryServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        primaryServer.createContext("/chat/completions", exchange -> {
            primaryCalls.incrementAndGet();
            primaryAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String mode = primaryMode.get();
            if ("HTTP_429".equals(mode)) {
                byte[] body = "{\"error\":\"quota exceeded\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(429, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
                return;
            }
            if ("PARTIAL_STREAM_FAIL".equals(mode)) {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write("data: {\"choices\":[{\"delta\":{\"content\":\"先输出一半\"}}]}\n\n"
                            .getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    // 非法 JSON 触发流中途异常
                    os.write("data: {broken-json\n\n".getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
                return;
            }
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (reqBody.contains("\"stream\":true")) {
                byte[] sse = ("data: {\"choices\":[{\"delta\":{\"content\":\"Gemini\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"回答\"}}]}\n\n"
                        + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, sse.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(sse);
                }
            } else {
                byte[] json = "{\"choices\":[{\"message\":{\"content\":\"Gemini同步\"}}]}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, json.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(json);
                }
            }
        });
        primaryServer.start();

        fallbackServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fallbackServer.createContext("/chat/completions", exchange -> {
            fallbackCalls.incrementAndGet();
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (reqBody.contains("\"stream\":true")) {
                byte[] sse = ("data: {\"choices\":[{\"delta\":{\"content\":\"DeepSeek\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"兜底\"}}]}\n\n"
                        + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, sse.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(sse);
                }
            } else {
                byte[] json = "{\"choices\":[{\"message\":{\"content\":\"DeepSeek同步兜底\"}}]}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, json.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(json);
                }
            }
        });
        fallbackServer.start();
    }

    @AfterEach
    void tearDown() {
        if (primaryServer != null) {
            primaryServer.stop(0);
        }
        if (fallbackServer != null) {
            fallbackServer.stop(0);
        }
    }

    private DeepSeekClient newClient(AiServiceProperties props) {
        DeepSeekClient client = new DeepSeekClient(props, new UpstreamGuard());
        client.init();
        return client;
    }

    private AiServiceProperties baseProps() {
        AiServiceProperties props = new AiServiceProperties();
        AiServiceProperties.Upstream u = props.getUpstream();
        u.setApiKey("primary-key");
        u.setModel("gemini-3.1-flash-lite");
        u.setBaseUrl("http://127.0.0.1:" + primaryServer.getAddress().getPort());
        u.setSentinelResource("test-primary-" + System.nanoTime());
        u.setStreamTimeoutSeconds(5);

        AiServiceProperties.Fallback fb = u.getFallback();
        fb.setApiKey("fallback-key");
        fb.setModel("deepseek-chat");
        fb.setBaseUrl("http://127.0.0.1:" + fallbackServer.getAddress().getPort());
        fb.setSentinelResource("test-fallback-" + System.nanoTime());
        return props;
    }

    @Test
    void primary_success_should_not_call_fallback() {
        DeepSeekClient client = newClient(baseProps());
        List<String> chunks = new ArrayList<>();
        AiUpstreamClient.StreamAnswer stream = client.stream(
                List.of(PromptMessage.user("hi")), chunks::add);
        assertThat(stream.content()).isEqualTo("Gemini回答");
        assertThat(chunks).containsExactly("Gemini", "回答");

        AiUpstreamClient.SyncAnswer sync = client.complete(List.of(PromptMessage.user("hi")));
        assertThat(sync.content()).isEqualTo("Gemini同步");
        assertThat(primaryCalls.get()).isEqualTo(2);
        assertThat(fallbackCalls.get()).isZero();
    }

    @Test
    void primary_429_should_fallback_seamlessly_for_both_stream_and_sync() {
        primaryMode.set("HTTP_429");
        DeepSeekClient client = newClient(baseProps());

        List<String> chunks = new ArrayList<>();
        AiUpstreamClient.StreamAnswer stream = client.stream(
                List.of(PromptMessage.user("hi")), chunks::add);
        assertThat(stream.content()).isEqualTo("DeepSeek兜底");
        assertThat(chunks).containsExactly("DeepSeek", "兜底");

        AiUpstreamClient.SyncAnswer sync = client.complete(List.of(PromptMessage.user("hi")));
        assertThat(sync.content()).isEqualTo("DeepSeek同步兜底");
        assertThat(primaryCalls.get()).isEqualTo(2);
        assertThat(fallbackCalls.get()).isEqualTo(2);
    }

    @Test
    void mid_stream_failure_after_first_chunk_should_not_fallback() {
        primaryMode.set("PARTIAL_STREAM_FAIL");
        DeepSeekClient client = newClient(baseProps());
        List<String> chunks = new ArrayList<>();

        assertThatThrownBy(() -> client.stream(List.of(PromptMessage.user("hi")), chunks::add))
                .isInstanceOf(UpstreamException.class);
        assertThat(chunks).containsExactly("先输出一半");
        assertThat(fallbackCalls.get()).isZero();
    }

    @Test
    void client_abort_should_not_fallback() {
        DeepSeekClient client = newClient(baseProps());
        assertThatThrownBy(() -> client.stream(List.of(PromptMessage.user("hi")), delta -> {
            throw new ClientAbortedException("client closed", null);
        })).isInstanceOf(ClientAbortedException.class);
        assertThat(fallbackCalls.get()).isZero();
    }

    @Test
    void api_key_file_should_load_trimmed_key(@TempDir Path tempDir) throws IOException {
        Path keyFile = tempDir.resolve("gemini-key");
        Files.writeString(keyFile, "  file-secret-key\n", StandardCharsets.UTF_8);

        AiServiceProperties props = baseProps();
        props.getUpstream().setApiKey("");
        props.getUpstream().setApiKeyFile(keyFile.toString());
        assertThat(props.isUpstreamConfigured()).isTrue();

        DeepSeekClient client = newClient(props);
        AiUpstreamClient.SyncAnswer sync = client.complete(List.of(PromptMessage.user("hi")));
        assertThat(sync.content()).isEqualTo("Gemini同步");
        assertThat(primaryAuthHeader.get()).isEqualTo("Bearer file-secret-key");
    }

    @Test
    void fallback_only_should_be_considered_configured_and_work() {
        AiServiceProperties props = baseProps();
        props.getUpstream().setApiKey("");
        props.getUpstream().setApiKeyFile("");
        assertThat(props.isUpstreamConfigured()).isTrue();
        assertThat(props.getUpstream().activeDisplayModel()).isEqualTo("deepseek-chat");

        DeepSeekClient client = newClient(props);
        AiUpstreamClient.SyncAnswer sync = client.complete(List.of(PromptMessage.user("hi")));
        assertThat(sync.content()).isEqualTo("DeepSeek同步兜底");
        assertThat(primaryCalls.get()).isZero();
        assertThat(fallbackCalls.get()).isEqualTo(1);
    }
}
