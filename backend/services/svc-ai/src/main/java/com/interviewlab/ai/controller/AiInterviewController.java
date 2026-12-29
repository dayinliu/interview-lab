package com.interviewlab.ai.controller;

import com.interviewlab.ai.dto.InterviewFinishVO;
import com.interviewlab.ai.dto.InterviewReplyReq;
import com.interviewlab.ai.dto.InterviewReportVO;
import com.interviewlab.ai.dto.InterviewStartReq;
import com.interviewlab.ai.service.InterviewService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;

/**
 * AI 模拟面试接口（05 §5.4.6 I9~I12）。
 * SSE 事件契约与 I7 同（05 §3）；一场 = 1 次面试配额（I9 消耗 interview 池）。
 */
@RestController
public class AiInterviewController {

    private final InterviewService interviewService;
    private final Executor streamExecutor;
    private final ScheduledExecutorService heartbeatScheduler;

    public AiInterviewController(InterviewService interviewService,
                                 @org.springframework.beans.factory.annotation.Qualifier("aiStreamExecutor")
                                 Executor streamExecutor,
                                 ScheduledExecutorService heartbeatScheduler) {
        this.interviewService = interviewService;
        this.streamExecutor = streamExecutor;
        this.heartbeatScheduler = heartbeatScheduler;
    }

    /** I9 开面：POST /interview/start（SSE）→ done{sessionId,interviewId,rounds,firstQuestion}。 */
    @PostMapping(value = "/interview/start", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter start(@Valid @RequestBody InterviewStartReq req) {
        UserPrincipal principal = CurrentUser.requireUser();
        InterviewService.PreparedStart prepared = interviewService.prepareStart(principal.userId(), req);
        SseEmitter emitter = new SseEmitter(0L);
        SseSink sink = new SseSink(emitter, heartbeatScheduler);
        sink.startHeartbeat();
        dispatch(() -> interviewService.streamStart(prepared, sink), sink);
        return emitter;
    }

    /** I10 应答：POST /interview/{sessionId}/reply（SSE）→ done{round,finished,nextQuestion?}。 */
    @PostMapping(value = "/interview/{sessionId}/reply", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter reply(@PathVariable("sessionId") long sessionId,
                            @Valid @RequestBody InterviewReplyReq req) {
        UserPrincipal principal = CurrentUser.requireUser();
        InterviewService.PreparedReply prepared =
                interviewService.prepareReply(principal.userId(), sessionId, req.content());
        SseEmitter emitter = new SseEmitter(0L);
        SseSink sink = new SseSink(emitter, heartbeatScheduler);
        sink.startHeartbeat();
        // 有界执行器拒绝（队列满）→ 释放轮次认领 + error 关流（InterviewService 收尾钩子）
        try {
            streamExecutor.execute(() -> interviewService.streamReply(prepared, sink));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            interviewService.onReplyDispatchRejected(prepared, sink);
        }
        return emitter;
    }

    /** 有界执行器派发（rev-sec S3）：拒绝 → error 事件 + 关流（不吊已接受连接）。 */
    private void dispatch(Runnable task, SseSink sink) {
        try {
            streamExecutor.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            sink.sendError(com.interviewlab.common.web.ErrorCode.G9901.getCode(), "服务繁忙，请稍后重试");
            sink.complete();
        }
    }

    /** I11 结束：POST /interview/{sessionId}/finish → {interviewId, status:SCORING}（评分异步）。 */
    @PostMapping("/interview/{sessionId}/finish")
    public Result<InterviewFinishVO> finish(@PathVariable("sessionId") long sessionId) {
        UserPrincipal principal = CurrentUser.requireUser();
        return Result.ok(interviewService.finish(principal.userId(), sessionId));
    }

    /** I12 报告：GET /interview/{sessionId}/report → {status:SCORING|DONE, scores?, summary?}。 */
    @GetMapping("/interview/{sessionId}/report")
    public Result<InterviewReportVO> report(@PathVariable("sessionId") long sessionId) {
        UserPrincipal principal = CurrentUser.requireUser();
        return Result.ok(interviewService.report(principal.userId(), sessionId));
    }
}
