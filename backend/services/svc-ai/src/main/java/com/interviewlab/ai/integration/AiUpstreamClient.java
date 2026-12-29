package com.interviewlab.ai.integration;

import java.util.List;

/**
 * AI 上游适配接口（真实可配置模型适配的唯一边界，integration 包）。
 *
 * <p>实现方 {@link DeepSeekClient} 走 OpenAI 兼容 /chat/completions 形制
 * （base-url/model/api-key/max-tokens 全部经 AiServiceProperties 注入）；
 * 熔断（Sentinel 异常比例 50% + 半开探测）与整体超时在该实现内部收口，
 * 失败一律抛 {@link UpstreamException}（调用方映射 502 A5201 或降级路径）。</p>
 */
public interface AiUpstreamClient {

    /**
     * 流式问答：增量经 {@code onDelta} 回调（逐 token），返回聚合结果。
     * 回调抛出的异常即客户端中断取消信号（实现方应中止上游请求并向外传播）。
     *
     * @param messages 提示消息序列（含 system + 历史 + 当前 user）
     * @param onDelta  增量文本回调
     * @return 聚合答案（含 token 用量，上游未回传用量时为 null）
     */
    StreamAnswer stream(List<PromptMessage> messages, java.util.function.Consumer<String> onDelta);

    /** 同步问答（评分等非流式场景）。 */
    SyncAnswer complete(List<PromptMessage> messages);

    /** 流式聚合结果。 */
    record StreamAnswer(String content, Long promptTokens, Long completionTokens) {
    }

    /** 同步结果。 */
    record SyncAnswer(String content, Long promptTokens, Long completionTokens) {
    }
}
