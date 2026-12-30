package com.interviewlab.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * svc-ai 配置绑定（v2.ai.*，凭据红线 03 §7：DEEPSEEK_API_KEY 等一律环境变量注入）。
 *
 * <ul>
 *   <li>enabled=false 或 api-key 为空 → AI 功能未开放（403 A2101），I1 configured=false；
 *       仅配置管理接口（I13）与会话管理（I3~I6 只读历史）不受影响；</li>
 *   <li>upstream.base-url 默认 DeepSeek 官方兼容端点，模型/参数全部可配置
 *       （AI_MODEL / AI_MAX_TOKENS / AI_RATE_LIMIT_PER_MIN 与 .env.example 对齐）；</li>
 *   <li>stream-timeout-seconds 为单次上游流式/同步调用的整体超时（05 L4：AI 首 token
 *       &lt;3s 为冒烟基线，不做上游压测）；超时计入熔断失败统计（02 §7）。</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "v2.ai")
public class AiServiceProperties {

    private boolean enabled = true;

    private Upstream upstream = new Upstream();

    private Quota quota = new Quota();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Upstream getUpstream() {
        return upstream;
    }

    public void setUpstream(Upstream upstream) {
        this.upstream = upstream;
    }

    public Quota getQuota() {
        return quota;
    }

    public void setQuota(Quota quota) {
        this.quota = quota;
    }

    /** AI 功能已开启且主上游或备用上游至少有一路配置了有效 Key。 */
    public boolean isUpstreamConfigured() {
        return enabled && upstream != null && upstream.isConfigured();
    }

    /** DeepSeek 兼容上游（OpenAI /chat/completions 形制）。 */
    public static class Upstream {

        /** 上游 API Key（环境变量 DEEPSEEK_API_KEY；为空 = 尝试 apiKeyFile 或备用上游）。 */
        private String apiKey = "";

        /** 上游 API Key 只读文件路径（环境变量 AI_API_KEY_FILE；可选，用于密钥文件挂载）。 */
        private String apiKeyFile = "";

        /** 模型名（环境变量 AI_MODEL）。 */
        private String model = "deepseek-chat";

        /** 上游端点 base-url（环境变量可覆盖，测试指向桩服务）。 */
        private String baseUrl = "https://api.deepseek.com";

        /** 备用上游配置（主上游不可用/429/熔断时自动回退）。 */
        private Fallback fallback = new Fallback();

        /** 单次调用 max_tokens。 */
        private int maxTokens = 8192;

        /** 单用户每分钟热点限流（A5102；02 §7 网关热参数限流的第二道防线）。 */
        private int rateLimitPerMin = 20;

        /** 流式/同步调用整体超时秒数（超时计入熔断失败统计）。 */
        private int streamTimeoutSeconds = 60;

        /** 连接超时秒数。 */
        private int connectTimeoutSeconds = 3;

        /** Sentinel 熔断资源名（测试用唯一名隔离规则，生产默认单资源）。 */
        private String sentinelResource = "deepseek-upstream";

        /** 熔断统计窗口毫秒（02 §7：异常比例 50%）。 */
        private int breakerStatIntervalMs = 10000;

        /** 熔断最小请求数（窗口内不足此数不统计比例，防冷启动误熔断）。 */
        private int breakerMinRequestAmount = 10;

        /** 熔断阈值：异常比例（0~1）。 */
        private double breakerErrorRatio = 0.5;

        /** 熔断恢复窗口秒（OPEN→HALF_OPEN 单探测）。 */
        private int breakerRecoverSeconds = 10;

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getApiKeyFile() {
            return apiKeyFile;
        }

        public void setApiKeyFile(String apiKeyFile) {
            this.apiKeyFile = apiKeyFile;
        }

        public Fallback getFallback() {
            return fallback;
        }

        public void setFallback(Fallback fallback) {
            this.fallback = fallback;
        }

        /** 解析主上游有效 Key（优先 apiKey，其次 apiKeyFile）。 */
        public String resolvePrimaryApiKey() {
            return resolveKey(apiKey, apiKeyFile);
        }

        /** 解析备用上游有效 Key（优先 fallback.apiKey，其次 fallback.apiKeyFile）。 */
        public String resolveFallbackApiKey() {
            if (fallback == null) {
                return "";
            }
            return resolveKey(fallback.getApiKey(), fallback.getApiKeyFile());
        }

        public boolean hasPrimary() {
            return !resolvePrimaryApiKey().isBlank()
                    && baseUrl != null && !baseUrl.isBlank()
                    && model != null && !model.isBlank();
        }

        public boolean hasFallback() {
            return fallback != null
                    && !resolveFallbackApiKey().isBlank()
                    && fallback.getBaseUrl() != null && !fallback.getBaseUrl().isBlank()
                    && fallback.getModel() != null && !fallback.getModel().isBlank();
        }

        public boolean isConfigured() {
            return hasPrimary() || hasFallback();
        }

        public String activeDisplayModel() {
            if (hasPrimary()) {
                return model;
            }
            if (hasFallback()) {
                return fallback.getModel();
            }
            return model;
        }

        private static String resolveKey(String inlineKey, String keyFile) {
            if (inlineKey != null && !inlineKey.isBlank()) {
                return inlineKey.trim();
            }
            if (keyFile == null || keyFile.isBlank()) {
                return "";
            }
            try {
                String content = Files.readString(Path.of(keyFile.trim()), StandardCharsets.UTF_8);
                return content == null ? "" : content.trim();
            } catch (IOException ignored) {
                return "";
            }
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }

        public int getRateLimitPerMin() {
            return rateLimitPerMin;
        }

        public void setRateLimitPerMin(int rateLimitPerMin) {
            this.rateLimitPerMin = rateLimitPerMin;
        }

        public int getStreamTimeoutSeconds() {
            return streamTimeoutSeconds;
        }

        public void setStreamTimeoutSeconds(int streamTimeoutSeconds) {
            this.streamTimeoutSeconds = streamTimeoutSeconds;
        }

        public int getConnectTimeoutSeconds() {
            return connectTimeoutSeconds;
        }

        public void setConnectTimeoutSeconds(int connectTimeoutSeconds) {
            this.connectTimeoutSeconds = connectTimeoutSeconds;
        }

        public String getSentinelResource() {
            return sentinelResource;
        }

        public void setSentinelResource(String sentinelResource) {
            this.sentinelResource = sentinelResource;
        }

        public int getBreakerStatIntervalMs() {
            return breakerStatIntervalMs;
        }

        public void setBreakerStatIntervalMs(int breakerStatIntervalMs) {
            this.breakerStatIntervalMs = breakerStatIntervalMs;
        }

        public int getBreakerMinRequestAmount() {
            return breakerMinRequestAmount;
        }

        public void setBreakerMinRequestAmount(int breakerMinRequestAmount) {
            this.breakerMinRequestAmount = breakerMinRequestAmount;
        }

        public double getBreakerErrorRatio() {
            return breakerErrorRatio;
        }

        public void setBreakerErrorRatio(double breakerErrorRatio) {
            this.breakerErrorRatio = breakerErrorRatio;
        }

        public int getBreakerRecoverSeconds() {
            return breakerRecoverSeconds;
        }

        public void setBreakerRecoverSeconds(int breakerRecoverSeconds) {
            this.breakerRecoverSeconds = breakerRecoverSeconds;
        }
    }

    /** 备用上游（OpenAI /chat/completions 兼容形制，如主上游为 Gemini 时的 DeepSeek 兜底）。 */
    public static class Fallback {

        private String apiKey = "";

        private String apiKeyFile = "";

        private String model = "";

        private String baseUrl = "";

        private String sentinelResource = "ai-upstream-fallback";

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getApiKeyFile() {
            return apiKeyFile;
        }

        public void setApiKeyFile(String apiKeyFile) {
            this.apiKeyFile = apiKeyFile;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getSentinelResource() {
            return sentinelResource;
        }

        public void setSentinelResource(String sentinelResource) {
            this.sentinelResource = sentinelResource;
        }
    }

    /** 配额默认值（I13 管理端可经 Redis 运行时覆盖，见 QuotaService）。 */
    public static class Quota {

        private int chatDailyLimit = 20;

        private int interviewDailyLimit = 3;

        public int getChatDailyLimit() {
            return chatDailyLimit;
        }

        public void setChatDailyLimit(int chatDailyLimit) {
            this.chatDailyLimit = chatDailyLimit;
        }

        public int getInterviewDailyLimit() {
            return interviewDailyLimit;
        }

        public void setInterviewDailyLimit(int interviewDailyLimit) {
            this.interviewDailyLimit = interviewDailyLimit;
        }
    }
}
