package com.interviewlab.ai.controller;

import com.interviewlab.ai.integration.ClientAbortedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SSE 出口的 {@link SseEmitter} 绑定实现。
 *
 * <ul>
 *   <li>心跳：共享调度器每 15s 发 SSE 注释行 {@code : ping}（05 §3），关流自动注销；</li>
 *   <li>客户端中断：send 抛 IOException → 归一 {@link ClientAbortedException}
 *       （ChatService/InterviewService 捕获后取消上游、落库已生成部分）；</li>
 *   <li>onCompletion/onTimeout 兜底置关流标志，防重复 complete。</li>
 * </ul>
 */
public class SseSink implements StreamSink {

    private static final Logger log = LoggerFactory.getLogger(SseSink.class);

    /** SSE 心跳间隔秒（05 §3 冻结）。 */
    public static final long HEARTBEAT_SECONDS = 15L;

    private final SseEmitter emitter;
    private final ScheduledExecutorService heartbeatScheduler;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean deltaSent = new AtomicBoolean(false);
    private volatile ScheduledFuture<?> heartbeatFuture;

    public SseSink(SseEmitter emitter, ScheduledExecutorService heartbeatScheduler) {
        this.emitter = emitter;
        this.heartbeatScheduler = heartbeatScheduler;
        emitter.onCompletion(this::markClosed);
        emitter.onTimeout(this::markClosed);
        emitter.onError(e -> markClosed());
    }

    /** 启动 15s 心跳（控制器开流后调用）。 */
    public void startHeartbeat() {
        heartbeatFuture = heartbeatScheduler.scheduleAtFixedRate(() -> {
            if (closed.get()) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (Exception e) {
                markClosed();
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    @Override
    public void sendDelta(String text) {
        requireOpen();
        try {
            emitter.send(SseEmitter.event().name("delta")
                    .data(new DeltaPayload(text)));
            deltaSent.set(true);
        } catch (IOException | IllegalStateException e) {
            throw new ClientAbortedException("客户端中断 SSE 连接", e);
        }
    }

    @Override
    public void sendDone(Object payload) {
        try {
            emitter.send(SseEmitter.event().name("done").data(payload));
        } catch (IOException | IllegalStateException e) {
            throw new ClientAbortedException("客户端中断 SSE 连接（done 阶段）", e);
        }
    }

    @Override
    public void sendError(String code, String message) {
        try {
            emitter.send(SseEmitter.event().name("error")
                    .data(new ErrorPayload(code, message)));
        } catch (IOException | IllegalStateException e) {
            log.warn("[Sse] error 事件发送失败（客户端已断开）: {}", message);
        }
    }

    @Override
    public void complete() {
        if (closed.compareAndSet(false, true)) {
            cancelHeartbeat();
            emitter.complete();
        }
    }

    @Override
    public boolean deltaSent() {
        return deltaSent.get();
    }

    private void requireOpen() {
        if (closed.get()) {
            throw new ClientAbortedException("SSE 连接已关闭", null);
        }
    }

    private void markClosed() {
        closed.set(true);
        cancelHeartbeat();
    }

    private void cancelHeartbeat() {
        ScheduledFuture<?> future = heartbeatFuture;
        if (future != null) {
            future.cancel(false);
        }
    }

    /** event: delta 载荷（05 §3 冻结形制）。 */
    public record DeltaPayload(String text) {
    }

    /** event: error 载荷（05 §3 冻结形制）。 */
    public record ErrorPayload(String code, String message) {
    }
}
