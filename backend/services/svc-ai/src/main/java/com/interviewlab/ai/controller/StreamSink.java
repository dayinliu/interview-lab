package com.interviewlab.ai.controller;

/**
 * SSE 流出口抽象（05 §3 事件契约：delta → done / error）。
 *
 * <p>Service 层面向本接口编程：L1 用收集实现断言事件序列（delta*→done/error），
 * 生产由 {@link SseSink} 绑定 {@link org.springframework.web.servlet.mvc.method.annotation.SseEmitter}。
 * 客户端中断（send 失败）→ {@link com.interviewlab.ai.integration.ClientAbortedException}，
 * 沿上游回调链取消模型请求（05 §3：取消上游并落库已生成部分）。</p>
 */
public interface StreamSink {

    /** event: delta，data: {"text":"增量"}。 */
    void sendDelta(String text);

    /** event: done，data 为最终结果 JSON。 */
    void sendDone(Object payload);

    /** event: error，data: {"code","message"}，随后关流。 */
    void sendError(String code, String message);

    /** 正常关流（done 之后）。 */
    void complete();

    /** 是否已发出过任何增量（上游失败发生在首 delta 前还是后的判定依据）。 */
    boolean deltaSent();
}
