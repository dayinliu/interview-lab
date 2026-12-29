package com.interviewlab.ai.integration;

/**
 * 客户端中断 SSE 连接（05 §3：服务端取消上游请求并落库已生成部分）。
 * 由 SseSink 在增量发送失败时抛出，沿回调链取消上游流；
 * {@link UpstreamGuard} 捕获后<b>不计入</b>上游熔断失败统计（非上游故障）。
 */
public class ClientAbortedException extends RuntimeException {

    public ClientAbortedException(String message, Throwable cause) {
        super(message, cause);
    }
}
