package com.interviewlab.ai.service;

import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.ai.controller.StreamSink;
import com.interviewlab.ai.dto.ChatDoneVO;
import com.interviewlab.ai.dto.ChatStreamReq;
import com.interviewlab.ai.dto.ChatSyncVO;
import com.interviewlab.ai.dto.SessionCreateReq;
import com.interviewlab.ai.entity.ChatMessage;
import com.interviewlab.ai.entity.ChatSession;
import com.interviewlab.ai.integration.AiUpstreamClient;
import com.interviewlab.ai.integration.PromptMessage;
import com.interviewlab.ai.integration.UpstreamException;
import com.interviewlab.ai.mapper.ChatMessageMapper;
import com.interviewlab.ai.mapper.ChatSessionMapper;
import com.interviewlab.ai.support.CollectingSink;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 问答编排 L1（05 §3 事件序列 delta→done/error 必测）：
 * 开流前判定（A2101/A1101/B3101/A3101）、配额/限流调用、题目上下文注入 prompt、
 * 流式成功序列、客户端中断落库部分内容、上游失败 error 事件、同步兜底 A5201。
 */
class ChatServiceTest {

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private AiUpstreamClient upstream;
    private QuotaService quotaService;
    private AiRateLimiter rateLimiter;
    private BankInternalClient bankClient;
    private ChatService chatService;

    private ChatSession session;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        upstream = mock(AiUpstreamClient.class);
        quotaService = mock(QuotaService.class);
        rateLimiter = mock(AiRateLimiter.class);
        bankClient = mock(BankInternalClient.class);
        AiServiceProperties properties = new AiServiceProperties();
        properties.getUpstream().setApiKey("test-key");
        chatService = new ChatService(sessionMapper, messageMapper, upstream, quotaService,
                rateLimiter, properties, bankClient);

        session = new ChatSession();
        session.setId(11L);
        session.setUserId(1L);
        session.setType(ChatSession.TYPE_CHAT);
        session.setTitle("HashMap");
        session.setStatus(ChatSession.STATUS_ACTIVE);
        // insert 回填自增 id
        doAnswer(inv -> {
            ChatSession s = inv.getArgument(0);
            s.setId(99L);
            return 1;
        }).when(sessionMapper).insert(any(ChatSession.class));
        doAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            m.setId(500L);
            return 1;
        }).when(messageMapper).insert(any(ChatMessage.class));
        when(quotaService.consume(anyLong(), any())).thenReturn(1L);
        when(rateLimiter.tryAcquire(anyLong())).thenReturn(true);
    }

    // ---- 开流前判定 ----

    @Test
    void prepare_should_throw_a2101_when_ai_disabled() {
        AiServiceProperties properties = new AiServiceProperties();
        properties.getUpstream().setApiKey("");
        ChatService disabled = new ChatService(sessionMapper, messageMapper, upstream,
                quotaService, rateLimiter, properties, bankClient);
        assertThatThrownBy(() -> disabled.prepareChat(1L, req("你好")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A2101));
    }

    @Test
    void prepare_should_throw_a1101_when_content_blank_or_overlong() {
        assertThatThrownBy(() -> chatService.prepareChat(1L, req("")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A1101));
        assertThatThrownBy(() -> chatService.prepareChat(1L, req("x".repeat(2001))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A1101));
    }

    @Test
    void prepare_should_throw_a5102_when_rate_limited() {
        when(rateLimiter.tryAcquire(1L)).thenReturn(false);
        assertThatThrownBy(() -> chatService.prepareChat(1L, req("你好")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A5102));
    }

    @Test
    void prepare_should_reject_foreign_or_closed_session_with_a3101() {
        session.setStatus(ChatSession.STATUS_FINISHED);
        when(sessionMapper.selectById(11L)).thenReturn(session);
        assertThatThrownBy(() -> chatService.prepareChat(1L, withSession(req("你好"), 11L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));

        session.setStatus(ChatSession.STATUS_ACTIVE);
        session.setUserId(2L);
        assertThatThrownBy(() -> chatService.prepareChat(1L, withSession(req("你好"), 11L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));
    }

    @Test
    void prepare_should_throw_b3101_when_question_offline() {
        when(bankClient.questionsBatch(anyString())).thenReturn(Result.ok(List.of(
                snap(7L, 0))));
        assertThatThrownBy(() -> chatService.prepareChat(1L, withQuestion(req("你好"), 7L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.B3101));
    }

    @Test
    void prepare_should_consume_quota_and_persist_user_message() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        // 按 orderByDesc(id) 语义：最新在前
        when(messageMapper.selectList(any())).thenReturn(List.of(
                userMsg(402L, "你好"),
                userMsg(401L, "上一轮提问"),
                assistantMsg(400L, "上一轮回答")));
        ChatService.Prepared prepared = chatService.prepareChat(1L, withSession(req("你好"), 11L));

        verify(quotaService).consume(1L, QuotaService.QuotaType.CHAT);
        assertThat(prepared.chatUsed()).isEqualTo(1L);
        verify(messageMapper).insert(argThat((ChatMessage m) ->
                ChatMessage.ROLE_USER.equals(m.getRole()) && "你好".equals(m.getContent())));
        // 历史 prompt：system 首位 + 升序历史（最后一条=当前 user 内容）
        List<PromptMessage> prompt = chatService.prompt(prepared);
        assertThat(prompt.get(0).role()).isEqualTo("system");
        assertThat(prompt.get(prompt.size() - 1)).isEqualTo(PromptMessage.user("你好"));
    }

    @Test
    void prompt_should_inject_question_context_from_bank_snap() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "这个怎么理解")));
        when(bankClient.questionsBatch(anyString())).thenReturn(Result.ok(List.of(
                snap(7L, 1))));

        ChatService.Prepared prepared = chatService.prepareChat(1L,
                withQuestion(withSession(req("这个怎么理解"), 11L), 7L));
        List<PromptMessage> prompt = chatService.prompt(prepared);
        assertThat(prompt.get(0).content())
                .contains("HashMap 八股").contains("java").contains("集合");
    }

    @Test
    void prompt_should_omit_context_but_continue_when_bank_degraded() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));
        when(bankClient.questionsBatch(anyString())).thenReturn(
                Result.fail(ErrorCode.G5301));

        ChatService.Prepared prepared = chatService.prepareChat(1L,
                withQuestion(withSession(req("你好"), 11L), 7L));
        assertThat(prepared.questionSnap()).isNull(); // 降级 fail-open
        assertThat(chatService.prompt(prepared).get(0).content()).doesNotContain("题目《");
    }

    // ---- 流式（05 §3 事件序列） ----

    @Test
    void stream_should_emit_delta_then_done_and_persist_assistant_message() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));
        when(upstream.stream(anyList(), any())).thenAnswer(inv -> {
            Consumer<String> onDelta = inv.getArgument(1);
            onDelta.accept("HashMap");
            onDelta.accept(" 底层是数组+链表");
            return new AiUpstreamClient.StreamAnswer("HashMap 底层是数组+链表", 30L, 40L);
        });

        CollectingSink sink = new CollectingSink();
        ChatService.Prepared prepared = chatService.prepareChat(1L, withSession(req("你好"), 11L));
        chatService.streamChat(prepared, sink);

        // delta* → done → 关流
        assertThat(sink.events).containsExactly("delta", "delta", "done");
        assertThat(sink.aggregated()).isEqualTo("HashMap 底层是数组+链表");
        ChatDoneVO done = (ChatDoneVO) sink.donePayload;
        assertThat(done.sessionId()).isEqualTo(11L);
        assertThat(done.messageId()).isEqualTo(500L);
        assertThat(done.chatUsed()).isEqualTo(1L);
        assertThat(sink.completed).isTrue();
        verify(messageMapper).insert(argThat((ChatMessage m) ->
                ChatMessage.ROLE_ASSISTANT.equals(m.getRole())
                        && m.getPromptTokens() == 30 && m.getCompletionTokens() == 40));
    }

    @Test
    void stream_should_persist_partial_and_close_quietly_on_client_abort() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));
        when(upstream.stream(anyList(), any())).thenAnswer(inv -> {
            Consumer<String> onDelta = inv.getArgument(1);
            onDelta.accept("部分生成");
            throw new com.interviewlab.ai.integration.ClientAbortedException("断开", null);
        });

        CollectingSink sink = new CollectingSink();
        ChatService.Prepared prepared = chatService.prepareChat(1L, withSession(req("你好"), 11L));
        chatService.streamChat(prepared, sink);

        // 中断：无 done/error，已生成部分落库（05 §3）
        assertThat(sink.events).containsExactly("delta");
        assertThat(sink.completed).isTrue();
        verify(messageMapper, times(1)).insert(argThat((ChatMessage m) ->
                ChatMessage.ROLE_ASSISTANT.equals(m.getRole())));
    }

    @Test
    void stream_should_send_error_event_on_upstream_failure() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));
        when(upstream.stream(anyList(), any())).thenThrow(new UpstreamException("boom"));

        CollectingSink sink = new CollectingSink();
        ChatService.Prepared prepared = chatService.prepareChat(1L, withSession(req("你好"), 11L));
        chatService.streamChat(prepared, sink);

        assertThat(sink.events).containsExactly("error");
        assertThat(sink.errorCode).isEqualTo("A5201");
        assertThat(sink.completed).isTrue();
        verify(messageMapper, never()).insert(argThat((ChatMessage m) ->
                ChatMessage.ROLE_ASSISTANT.equals(m.getRole())));
    }

    // ---- I8 同步 ----

    @Test
    void sync_should_return_content_and_map_upstream_failure_to_a5201() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));
        when(upstream.complete(anyList()))
                .thenReturn(new AiUpstreamClient.SyncAnswer("同步回答", 10L, 20L));

        ChatSyncVO vo = chatService.syncChat(1L, withSession(req("你好"), 11L));
        assertThat(vo.content()).isEqualTo("同步回答");
        assertThat(vo.chatUsed()).isEqualTo(1L);

        when(upstream.complete(anyList())).thenThrow(new UpstreamException("boom"));
        assertThatThrownBy(() -> chatService.syncChat(1L, withSession(req("你好"), 11L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A5201));
    }

    // ---- 配额消耗时序与退款（rev-arch F7 / rev-qual F8） ----

    @Test
    void prepare_should_not_consume_quota_when_session_validation_fails() {
        session.setStatus(ChatSession.STATUS_FINISHED);
        when(sessionMapper.selectById(11L)).thenReturn(session);
        assertThatThrownBy(() -> chatService.prepareChat(1L, withSession(req("你好"), 11L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));
        // 确定性校验失败路径不烧当日额度（消耗点已移到全部校验之后）
        verify(quotaService, never()).consume(anyLong(), any());
    }

    @Test
    void prepare_should_not_consume_quota_when_question_offline() {
        when(bankClient.questionsBatch(anyString())).thenReturn(Result.ok(List.of(snap(7L, 0))));
        assertThatThrownBy(() -> chatService.prepareChat(1L, withQuestion(req("你好"), 7L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.B3101));
        verify(quotaService, never()).consume(anyLong(), any());
    }

    @Test
    void stream_upstream_failure_should_release_quota_once() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));
        when(upstream.stream(anyList(), any())).thenThrow(new UpstreamException("boom"));

        CollectingSink sink = new CollectingSink();
        ChatService.Prepared prepared = chatService.prepareChat(1L, withSession(req("你好"), 11L));
        chatService.streamChat(prepared, sink);

        verify(quotaService).release(1L, QuotaService.QuotaType.CHAT);
    }

    @Test
    void sync_upstream_failure_should_release_quota_but_client_abort_should_not() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));

        when(upstream.complete(anyList())).thenThrow(new UpstreamException("boom"));
        assertThatThrownBy(() -> chatService.syncChat(1L, withSession(req("你好"), 11L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A5201));
        verify(quotaService).release(1L, QuotaService.QuotaType.CHAT);

        // 客户端中断（已产出部分内容并落库）→ 配额不退（真实成本口径）
        org.mockito.Mockito.reset(quotaService);
        when(sessionMapper.selectById(11L)).thenReturn(session);
        when(messageMapper.selectList(any())).thenReturn(List.of(userMsg(402L, "你好")));
        when(upstream.stream(anyList(), any())).thenAnswer(inv -> {
            Consumer<String> onDelta = inv.getArgument(1);
            onDelta.accept("部分生成");
            throw new com.interviewlab.ai.integration.ClientAbortedException("断开", null);
        });
        CollectingSink sink = new CollectingSink();
        ChatService.Prepared prepared = chatService.prepareChat(1L, withSession(req("你好"), 11L));
        chatService.streamChat(prepared, sink);
        verify(quotaService, never()).release(anyLong(), any());
    }

    // ---- I1/I4 ----

    @Test
    void model_info_should_reflect_configured_state() {
        assertThat(chatService.modelInfo()).isEqualTo(
                new com.interviewlab.ai.dto.ModelVO("deepseek-chat", true));
        AiServiceProperties properties = new AiServiceProperties();
        properties.setEnabled(false);
        properties.getUpstream().setApiKey("k");
        ChatService disabled = new ChatService(sessionMapper, messageMapper, upstream,
                quotaService, rateLimiter, properties, bankClient);
        assertThat(disabled.modelInfo().configured()).isFalse();
    }

    @Test
    void create_session_should_validate_type_and_question() {
        assertThatThrownBy(() -> chatService.createSession(1L, new SessionCreateReq("FOO", null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> chatService.createSession(1L,
                new SessionCreateReq("INTERVIEW", null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A1101));
        // 题目合法 → 标题取快照
        when(bankClient.questionsBatch(anyString())).thenReturn(Result.ok(List.of(snap(7L, 1))));
        long id = chatService.createSession(1L, new SessionCreateReq("CHAT", 7L, null));
        assertThat(id).isEqualTo(99L);
        verify(sessionMapper).insert(argThat((ChatSession s) -> "HashMap 八股".equals(s.getTitle())));
    }

    @Test
    void create_session_should_throw_b3101_when_bank_says_missing() {
        when(bankClient.questionsBatch(anyString())).thenReturn(Result.ok(List.of()));
        assertThatThrownBy(() -> chatService.createSession(1L,
                new SessionCreateReq("CHAT", 7L, null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.B3101));
    }

    // ---- I5/I6 ----

    @Test
    void messages_should_require_own_session() {
        when(sessionMapper.selectById(11L)).thenReturn(session);
        assertThat(chatService.messages(1L, 11L)).isNotNull();

        session.setUserId(2L);
        assertThatThrownBy(() -> chatService.messages(1L, 11L))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));
    }

    @Test
    void delete_should_be_idempotent_for_owner_but_reject_foreign() {
        when(sessionMapper.update(any(), any())).thenReturn(1);
        chatService.deleteSession(1L, 11L);
        verify(sessionMapper).update(any(),
                argThat(w -> true));

        // 无行更新 + 属他人 → A3101；已删（查无）→ 幂等
        when(sessionMapper.update(any(), any())).thenReturn(0);
        when(sessionMapper.selectById(11L)).thenReturn(session);
        session.setUserId(2L);
        assertThatThrownBy(() -> chatService.deleteSession(1L, 11L))
                .isInstanceOf(BizException.class);
        session.setUserId(1L);
        session.setStatus(ChatSession.STATUS_DELETED);
        chatService.deleteSession(1L, 11L); // 幂等不抛
    }

    // ---- helpers ----

    private static ChatStreamReq req(String content) {
        return new ChatStreamReq(null, null, content);
    }

    private static ChatStreamReq withSession(ChatStreamReq base, long sessionId) {
        return new ChatStreamReq(sessionId, base.questionId(), base.content());
    }

    private static ChatStreamReq withQuestion(ChatStreamReq base, long questionId) {
        return new ChatStreamReq(base.sessionId(), questionId, base.content());
    }

    private static QuestionSnapDTO snap(long id, int status) {
        return new QuestionSnapDTO(id, "HashMap 八股", 2, "java", 3L, "集合", status);
    }

    private static ChatMessage userMsg(long id, String content) {
        ChatMessage m = new ChatMessage();
        m.setId(id);
        m.setSessionId(11L);
        m.setRole(ChatMessage.ROLE_USER);
        m.setContent(content);
        m.setCreatedAt(LocalDateTime.now());
        return m;
    }

    private static ChatMessage assistantMsg(long id, String content) {
        ChatMessage m = userMsg(id, content);
        m.setRole(ChatMessage.ROLE_ASSISTANT);
        return m;
    }
}
