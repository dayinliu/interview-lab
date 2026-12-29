package com.interviewlab.ai.integration;

/**
 * AI 上游调用失败（连接失败/非 2xx/超时/SSE 中断/Sentinel 熔断 BlockException 归一）。
 * 调用方统一映射：流式已开流 → SSE error 事件；未开流 → 502 A5201 envelope；
 * 评分路径 → 本地启发式降级（ScoringService）。
 */
public class UpstreamException extends RuntimeException {

    public UpstreamException(String message) {
        super(message);
    }

    public UpstreamException(String message, Throwable cause) {
        super(message, cause);
    }
}
