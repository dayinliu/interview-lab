package com.interviewlab.ai.controller;

import com.interviewlab.ai.dto.ChatDoneVO;
import com.interviewlab.ai.dto.ChatStreamReq;
import com.interviewlab.ai.dto.ChatSyncVO;
import com.interviewlab.ai.dto.MessageVO;
import com.interviewlab.ai.dto.ModelVO;
import com.interviewlab.ai.dto.QuotaVO;
import com.interviewlab.ai.dto.SessionCreateReq;
import com.interviewlab.ai.dto.SessionVO;
import com.interviewlab.ai.service.ChatService;
import com.interviewlab.ai.service.QuotaService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;

/**
 * AI 问答用户面接口（05 §5.4.6 I1~I8，前缀 /api/ai 经网关 StripPrefix=2）。
 *
 * <p>SSE 契约（05 §3）：POST + ReadableStream（规避 EventSource 不支持 POST）；
 * 事件 delta → done / error，15s 注释行心跳；开流前的语义错误以标准 envelope
 * 返回（{@link ChatService#prepareChat} 在 emitter 建立前抛出）。</p>
 */
@RestController
@RequestMapping
public class AiChatController {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AiChatController.class);

    private final ChatService chatService;
    private final QuotaService quotaService;
    private final Executor streamExecutor;
    private final ScheduledExecutorService heartbeatScheduler;

    public AiChatController(ChatService chatService, QuotaService quotaService,
                            @org.springframework.beans.factory.annotation.Qualifier("aiStreamExecutor")
                            Executor streamExecutor,
                            ScheduledExecutorService heartbeatScheduler) {
        this.chatService = chatService;
        this.quotaService = quotaService;
        this.streamExecutor = streamExecutor;
        this.heartbeatScheduler = heartbeatScheduler;
    }

    /** I1 当前模型：GET /model → {model, configured}。 */
    @GetMapping("/model")
    public Result<ModelVO> model() {
        CurrentUser.requireUser();
        return Result.ok(chatService.modelInfo());
    }

    /** I2 当日配额：GET /quota → {chat:{used,limit}, interview:{used,limit}}。 */
    @GetMapping("/quota")
    public Result<QuotaVO> quota() {
        long userId = CurrentUser.requireUser().userId();
        QuotaService.QuotaConfig config = quotaService.currentConfig();
        QuotaService.QuotaUsage chat = quotaService.usage(userId, QuotaService.QuotaType.CHAT);
        QuotaService.QuotaUsage interview = quotaService.usage(userId, QuotaService.QuotaType.INTERVIEW);
        return Result.ok(new QuotaVO(
                new com.interviewlab.ai.dto.QuotaUsageVO(chat.used(), chat.limit()),
                new com.interviewlab.ai.dto.QuotaUsageVO(interview.used(), interview.limit())));
    }

    /** I3 会话列表：GET /sessions?PageReq&type?=CHAT|INTERVIEW。 */
    @GetMapping("/sessions")
    public Result<PageVO<SessionVO>> sessions(@Valid PageReq pageReq,
                                              @RequestParam(value = "type", required = false) String type) {
        long userId = CurrentUser.requireUser().userId();
        return Result.ok(chatService.listSessions(userId, pageReq, type));
    }

    /** I4 建会话：POST /sessions {type, questionId?, positionCode?} → {sessionId}。 */
    @PostMapping("/sessions")
    public Result<java.util.Map<String, Long>> createSession(@Valid @RequestBody SessionCreateReq req) {
        long userId = CurrentUser.requireUser().userId();
        return Result.ok(java.util.Map.of("sessionId", chatService.createSession(userId, req)));
    }

    /** I5 消息历史：GET /sessions/{id}/messages → List<MessageVO>。 */
    @GetMapping("/sessions/{id}/messages")
    public Result<List<MessageVO>> messages(@PathVariable("id") long id) {
        long userId = CurrentUser.requireUser().userId();
        return Result.ok(chatService.messages(userId, id));
    }

    /** I6 删除会话：DELETE /sessions/{id}（幂等，status=0）。 */
    @DeleteMapping("/sessions/{id}")
    public Result<Void> deleteSession(@PathVariable("id") long id) {
        long userId = CurrentUser.requireUser().userId();
        chatService.deleteSession(userId, id);
        return Result.ok();
    }

    /** I7 流式问答：POST /chat/stream（SSE，开流前判定见 ChatService）。 */
    @PostMapping(value = "/chat/stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter chatStream(@Valid @RequestBody ChatStreamReq req) {
        UserPrincipal principal = CurrentUser.requireUser();
        ChatService.Prepared prepared = chatService.prepareChat(principal.userId(), req);
        SseEmitter emitter = new SseEmitter(0L);
        SseSink sink = new SseSink(emitter, heartbeatScheduler);
        sink.startHeartbeat();
        dispatch(() -> chatService.streamChat(prepared, sink), sink);
        return emitter;
    }

    /**
     * 有界执行器派发（rev-sec S3）：队列满/线程占满 → Abort 抛
     * {@code RejectedExecutionException} → error 事件（G9901）+ 关流；
     * 连接尚未产生 delta，直接关闭不吊客户端。
     */
    private void dispatch(Runnable task, SseSink sink) {
        try {
            streamExecutor.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("[ai] 流任务被拒绝（队列满）——error 事件关流");
            sink.sendError(com.interviewlab.common.web.ErrorCode.G9901.getCode(), "服务繁忙，请稍后重试");
            sink.complete();
        }
    }

    /** I8 同步问答：POST /chat → {sessionId, content, chatUsed}（非流式兜底）。 */
    @PostMapping("/chat")
    public Result<ChatSyncVO> chat(@Valid @RequestBody ChatStreamReq req) {
        UserPrincipal principal = CurrentUser.requireUser();
        return Result.ok(chatService.syncChat(principal.userId(), req));
    }
}
