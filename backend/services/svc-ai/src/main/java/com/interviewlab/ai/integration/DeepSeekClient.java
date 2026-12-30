package com.interviewlab.ai.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.interviewlab.ai.config.AiServiceProperties;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * DeepSeek 兼容上游适配（真实可配置模型适配，integration 层唯一 HTTP 出口）。
 *
 * <ul>
 *   <li>OpenAI 形制 {@code POST {base-url}/chat/completions}；
 *       stream=true 时逐行解析 SSE：{@code data: {choices[0].delta.content}}，
 *       {@code data: [DONE]} 终止；usage 字段回传 token 用量（stream 模式下
 *       DeepSeek 在最后分块携带 usage，OpenAI 兼容实现可选，缺失记 null）；</li>
 *   <li>整体超时三层（rev-arch F4 修复后）：① 连接+首字节经
 *       {@link HttpRequest#timeout(Duration)}（仅覆盖到响应头）；② 行级 deadline
 *       检查兜底「慢滴」（逐行间隔拖长）；③ <b>读停滞 watchdog</b>——{@code readLine}
 *       阻塞期间 ①② 均无法执行，上游发完头后静默断流会永久挂住流线程，
 *       watchdog 到期从守护线程 {@code close()} 流使阻塞读抛出 → 归一
 *       UpstreamException（计入熔断失败统计）并释放线程；流式与同步读共用；</li>
 *   <li>Sentinel 熔断经 {@link UpstreamGuard} 收口（异常比例 50% + 半开探测，
 *       02 §7 冻结）；所有失败归一 {@link UpstreamException}。</li>
 * </ul>
 */
@Component
public class DeepSeekClient implements AiUpstreamClient {

    private static final Logger log = LoggerFactory.getLogger(DeepSeekClient.class);

    private static final String DONE_MARKER = "[DONE]";

    private final AiServiceProperties properties;
    private final UpstreamGuard guard;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /** 读停滞 watchdog 调度器（到期关流释放阻塞读线程；单线程守护足够——仅做 close）。 */
    private final java.util.concurrent.ScheduledExecutorService watchdog =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "ai-upstream-watchdog");
                thread.setDaemon(true);
                return thread;
            });

    private HttpClient httpClient;

    public DeepSeekClient(AiServiceProperties properties, UpstreamGuard guard) {
        this.properties = properties;
        this.guard = guard;
    }

    @PostConstruct
    void init() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.getUpstream().getConnectTimeoutSeconds()))
                .build();
        AiServiceProperties.Upstream cfg = properties.getUpstream();
        // jar 内默认规则随启动加载（02 §7：保证离线可用）
        guard.registerRule(cfg.getSentinelResource(),
                cfg.getBreakerErrorRatio(),
                cfg.getBreakerStatIntervalMs(),
                cfg.getBreakerMinRequestAmount(),
                cfg.getBreakerRecoverSeconds());
        AiServiceProperties.Fallback fb = cfg.getFallback();
        if (fb != null
                && fb.getSentinelResource() != null
                && !fb.getSentinelResource().isBlank()
                && !fb.getSentinelResource().equals(cfg.getSentinelResource())) {
            guard.registerRule(fb.getSentinelResource(),
                    cfg.getBreakerErrorRatio(),
                    cfg.getBreakerStatIntervalMs(),
                    cfg.getBreakerMinRequestAmount(),
                    cfg.getBreakerRecoverSeconds());
        }
    }

    @jakarta.annotation.PreDestroy
    void shutdownWatchdog() {
        watchdog.shutdownNow();
    }

    @Override
    public StreamAnswer stream(List<PromptMessage> messages, Consumer<String> onDelta) {
        Target primary = primaryTarget();
        Target fallback = fallbackTarget();
        if (primary != null) {
            AtomicBoolean emitted = new AtomicBoolean(false);
            Consumer<String> trackedDelta = text -> {
                if (text != null && !text.isEmpty()) {
                    emitted.set(true);
                }
                onDelta.accept(text);
            };
            try {
                return guard.execute(primary.sentinelResource(),
                        () -> doRequest(primary, messages, true, trackedDelta));
            } catch (ClientAbortedException e) {
                throw e;
            } catch (UpstreamException primaryEx) {
                if (fallback != null && !emitted.get()) {
                    log.warn("[Upstream] 主上游流式首包前失败，自动回退备用上游 primaryModel={} fallbackModel={} fallbackEndpoint={}/chat/completions reason={}",
                            primary.model(), fallback.model(), fallback.baseUrl(), primaryEx.getMessage());
                    return guard.execute(fallback.sentinelResource(),
                            () -> doRequest(fallback, messages, true, onDelta));
                }
                throw primaryEx;
            }
        }
        if (fallback != null) {
            return guard.execute(fallback.sentinelResource(),
                    () -> doRequest(fallback, messages, true, onDelta));
        }
        Target defaultPrimary = rawPrimaryTarget();
        return guard.execute(defaultPrimary.sentinelResource(),
                () -> doRequest(defaultPrimary, messages, true, onDelta));
    }

    @Override
    public SyncAnswer complete(List<PromptMessage> messages) {
        Target primary = primaryTarget();
        Target fallback = fallbackTarget();
        StreamAnswer answer;
        if (primary != null) {
            try {
                answer = guard.execute(primary.sentinelResource(),
                        () -> doRequest(primary, messages, false, null));
            } catch (UpstreamException primaryEx) {
                if (fallback != null) {
                    log.warn("[Upstream] 主上游同步调用失败，自动回退备用上游 primaryModel={} fallbackModel={} fallbackEndpoint={}/chat/completions reason={}",
                            primary.model(), fallback.model(), fallback.baseUrl(), primaryEx.getMessage());
                    answer = guard.execute(fallback.sentinelResource(),
                            () -> doRequest(fallback, messages, false, null));
                } else {
                    throw primaryEx;
                }
            }
        } else if (fallback != null) {
            answer = guard.execute(fallback.sentinelResource(),
                    () -> doRequest(fallback, messages, false, null));
        } else {
            Target defaultPrimary = rawPrimaryTarget();
            answer = guard.execute(defaultPrimary.sentinelResource(),
                    () -> doRequest(defaultPrimary, messages, false, null));
        }
        return new SyncAnswer(answer.content(), answer.promptTokens(), answer.completionTokens());
    }

    // ---- 内部实现 ----

    private record Target(String role, String baseUrl, String model, String apiKey, String sentinelResource) {
    }

    private Target primaryTarget() {
        AiServiceProperties.Upstream cfg = properties.getUpstream();
        if (!cfg.hasPrimary()) {
            return null;
        }
        return new Target("primary", normalizeBaseUrl(cfg.getBaseUrl()), cfg.getModel(),
                cfg.resolvePrimaryApiKey(), cfg.getSentinelResource());
    }

    private Target rawPrimaryTarget() {
        AiServiceProperties.Upstream cfg = properties.getUpstream();
        return new Target("primary", normalizeBaseUrl(cfg.getBaseUrl()), cfg.getModel(),
                cfg.resolvePrimaryApiKey(), cfg.getSentinelResource());
    }

    private Target fallbackTarget() {
        AiServiceProperties.Upstream cfg = properties.getUpstream();
        if (!cfg.hasFallback()) {
            return null;
        }
        AiServiceProperties.Fallback fb = cfg.getFallback();
        String resource = (fb.getSentinelResource() == null || fb.getSentinelResource().isBlank())
                ? "ai-upstream-fallback"
                : fb.getSentinelResource();
        return new Target("fallback", normalizeBaseUrl(fb.getBaseUrl()), fb.getModel(),
                cfg.resolveFallbackApiKey(), resource);
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null) {
            return "";
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private StreamAnswer doRequest(Target target, List<PromptMessage> messages, boolean stream,
                                   Consumer<String> onDelta) {
        AiServiceProperties.Upstream cfg = properties.getUpstream();
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", target.model());
        body.put("stream", stream);
        body.put("max_tokens", cfg.getMaxTokens());
        ArrayNode array = body.putArray("messages");
        for (PromptMessage message : messages) {
            ObjectNode item = array.addObject();
            item.put("role", message.role());
            item.put("content", message.content());
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(target.baseUrl() + "/chat/completions"))
                .timeout(Duration.ofSeconds(cfg.getStreamTimeoutSeconds()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + target.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();

        // 调用方不可见 Key：仅记端点与模型（脱敏红线 03 §5，AI 上游 Key 禁落日志）
        log.info("[Upstream] 请求上游 role={} stream={} model={} endpoint={}/chat/completions",
                target.role(), stream, target.model(), target.baseUrl());

        long deadlineNanos = System.nanoTime()
                + Duration.ofSeconds(cfg.getStreamTimeoutSeconds()).toNanos();
        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new UpstreamException("AI 上游连接/首字节超时", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException("AI 上游请求被中断", e);
        } catch (IOException e) {
            throw new UpstreamException("AI 上游连接失败: " + e.getClass().getSimpleName(), e);
        }

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            // 错误体不落日志（可能回显敏感参数），仅状态码
            throw new UpstreamException("AI 上游返回非 2xx: HTTP " + response.statusCode());
        }

        try {
            try (InputStream in = response.body()) {
                // 读停滞 watchdog（rev-arch F4）：阻塞中的 readLine/read 不受 ①请求超时
                // ②行级 deadline 约束，到期由守护线程关流令其抛出，线程必然释放
                java.util.concurrent.ScheduledFuture<?> watch = watchdog.schedule(
                        () -> closeQuietly(in),
                        deadlineNanos - System.nanoTime(),
                        java.util.concurrent.TimeUnit.NANOSECONDS);
                try {
                    if (stream) {
                        return readStream(in, deadlineNanos, onDelta);
                    }
                    AiUpstreamClient.SyncAnswer sync = readSync(in);
                    return new AiUpstreamClient.StreamAnswer(sync.content(), sync.promptTokens(),
                            sync.completionTokens());
                } finally {
                    watch.cancel(false);
                }
            }
        } catch (IOException e) {
            if (System.nanoTime() > deadlineNanos) {
                // watchdog 已关流（或整体超时后自然失败）：归一为可观测的上游超时
                throw new UpstreamException("AI 上游读停滞/整体超时（watchdog 关流释放线程）", e);
            }
            throw new UpstreamException("AI 上游流读取失败", e);
        }
    }

    /** watchdog 到期回调：关流使阻塞读抛出（幂等，正常完成路径先行 cancel）。 */
    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // 关流失败无需处理：TTL 语义由调用方的 deadline 检查兜底
        }
    }

    /** SSE 逐行解析：delta 回调 + [DONE] 终止 + usage 捕获。 */
    private StreamAnswer readStream(InputStream in, long deadlineNanos,
                                    Consumer<String> onDelta) throws IOException {
        StringBuilder aggregated = new StringBuilder();
        Long promptTokens = null;
        Long completionTokens = null;
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            checkDeadline(deadlineNanos);
            if (!line.startsWith("data:")) {
                continue;
            }
            String payload = line.substring("data:".length()).trim();
            if (payload.isEmpty() || DONE_MARKER.equals(payload)) {
                if (DONE_MARKER.equals(payload)) {
                    break;
                }
                continue;
            }
            JsonNode node = objectMapper.readTree(payload);
            JsonNode usage = node.path("usage");
            if (usage.isObject()) {
                promptTokens = longOrNull(usage, "prompt_tokens", promptTokens);
                completionTokens = longOrNull(usage, "completion_tokens", completionTokens);
            }
            JsonNode delta = node.path("choices").path(0).path("delta").path("content");
            if (!delta.isMissingNode() && !delta.isNull()) {
                String text = delta.asText();
                aggregated.append(text);
                onDelta.accept(text);
            }
        }
        return new StreamAnswer(aggregated.toString(), promptTokens, completionTokens);
    }

    /** 同步解析（stream=false）：choices[0].message.content。 */
    private SyncAnswer readSync(InputStream in) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder body = new StringBuilder();
            char[] buffer = new char[2048];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                body.append(buffer, 0, read);
            }
            JsonNode node = objectMapper.readTree(body.toString());
            String content = node.path("choices").path(0).path("message").path("content").asText("");
            JsonNode usage = node.path("usage");
            Long promptTokens = usage.isObject() ? longOrNull(usage, "prompt_tokens", null) : null;
            Long completionTokens = usage.isObject() ? longOrNull(usage, "completion_tokens", null) : null;
            return new SyncAnswer(content, promptTokens, completionTokens);
        }
    }

    /** 行级 deadline 检查（慢滴流兜底，与 HttpRequest.timeout 双保险）。 */
    private void checkDeadline(long deadlineNanos) {
        if (System.nanoTime() > deadlineNanos) {
            throw new UpstreamException("AI 上游响应整体超时（流式慢滴）");
        }
    }

    private static Long longOrNull(JsonNode usage, String field, Long current) {
        if (current != null) {
            return current;
        }
        JsonNode value = usage.path(field);
        return value.isNumber() ? value.asLong() : null;
    }
}
