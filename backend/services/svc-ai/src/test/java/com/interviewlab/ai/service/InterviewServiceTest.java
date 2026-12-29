package com.interviewlab.ai.service;

import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.ai.dto.InterviewFinishVO;
import com.interviewlab.ai.dto.InterviewReportVO;
import com.interviewlab.ai.dto.InterviewStartReq;
import com.interviewlab.ai.entity.ChatMessage;
import com.interviewlab.ai.entity.ChatSession;
import com.interviewlab.ai.entity.InterviewRecord;
import com.interviewlab.ai.integration.AiUpstreamClient;
import com.interviewlab.ai.integration.ClientAbortedException;
import com.interviewlab.ai.integration.UpstreamException;
import com.interviewlab.ai.mapper.ChatMessageMapper;
import com.interviewlab.ai.mapper.ChatSessionMapper;
import com.interviewlab.ai.mapper.InterviewRecordMapper;
import com.interviewlab.ai.support.CollectingSink;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.dto.QuestionSampleResult;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模拟面试 L1（J6 服务端等价断言）：
 * I9 校验链（A1101 各形态）+ 面试配额（一场一次）+ B32 真实抽样出题大纲
 * + 首问流式 done 载荷；I10 轮次推进（assistant 计数）与最后一轮判定；
 * I11 异步评分落库与降级启发式；I12 SCORING/DONE；nextQuestion 标记解析。
 */
class InterviewServiceTest {

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private InterviewRecordMapper recordMapper;
    private AiUpstreamClient upstream;
    private QuotaService quotaService;
    private AiRateLimiter rateLimiter;
    private BankInternalClient bankClient;
    private LearningInternalClient learningClient;
    private InterviewReplyGuard replyGuard;
    private InterviewService interviewService;

    /** 直跑 executor（I11 异步评分在测试中同步执行）。 */
    private static final Executor DIRECT = Runnable::run;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        recordMapper = mock(InterviewRecordMapper.class);
        upstream = mock(AiUpstreamClient.class);
        quotaService = mock(QuotaService.class);
        rateLimiter = mock(AiRateLimiter.class);
        bankClient = mock(BankInternalClient.class);
        learningClient = mock(LearningInternalClient.class);
        AiServiceProperties properties = new AiServiceProperties();
        properties.getUpstream().setApiKey("k");
        replyGuard = mock(InterviewReplyGuard.class);
        org.mockito.Mockito.when(replyGuard.tryClaim(anyLong(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(true);
        interviewService = new InterviewService(sessionMapper, messageMapper, recordMapper,
                upstream, quotaService, rateLimiter, bankClient, learningClient,
                new ScoringService(upstream), replyGuard, properties, DIRECT);
        doAnswer(inv -> {
            Object e = inv.getArgument(0);
            if (e instanceof ChatSession s) {
                s.setId(88L);
            } else if (e instanceof InterviewRecord r) {
                r.setId(10L);
            }
            return 1;
        }).when(sessionMapper).insert(any(ChatSession.class));
        doAnswer(inv -> {
            Object e = inv.getArgument(0);
            if (e instanceof InterviewRecord r) {
                r.setId(10L);
            }
            return 1;
        }).when(recordMapper).insert(any(InterviewRecord.class));
        when(rateLimiter.tryAcquire(anyLong())).thenReturn(true);
        when(learningClient.summary(anyLong())).thenReturn(Result.fail(ErrorCode.G5301));
    }

    // ---- I9 ----

    @Test
    void start_should_validate_params_with_a1101() {
        assertThatThrownBy(() -> interviewService.prepareStart(1L,
                new InterviewStartReq(" ", 2, 5)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A1101));
        assertThatThrownBy(() -> interviewService.prepareStart(1L,
                new InterviewStartReq("java", 5, 5)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A1101));
        assertThatThrownBy(() -> interviewService.prepareStart(1L,
                new InterviewStartReq("java", 2, 11)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A1101));
    }

    @Test
    void start_should_consume_interview_quota_and_build_plan_from_bank_sample() {
        // B32 抽样仅返回 1 条（不足 rounds=3 → 缺省轮补位）
        when(bankClient.questionsSample(eq("java"), eq((Long) null), eq(2), eq(3)))
                .thenReturn(QuestionSampleResult.ok(List.of(
                        new QuestionSnapDTO(7L, "HashMap 扩容", 2, "java", 3L, "集合", 1)), true));

        InterviewService.PreparedStart prepared =
                interviewService.prepareStart(1L, new InterviewStartReq("java", 2, 3));

        verify(quotaService).consume(1L, QuotaService.QuotaType.INTERVIEW);
        assertThat(prepared.rounds()).isEqualTo(3);
        ArgumentCaptor<InterviewRecord> record = ArgumentCaptor.forClass(InterviewRecord.class);
        verify(recordMapper).insert(record.capture());
        assertThat(record.getValue().getPlan()).contains("HashMap 扩容").contains("岗位综合能力评估");
        assertThat(prepared.prompt().get(0).content()).contains("java").contains("共 3 轮");
    }

    @Test
    void start_should_continue_when_bank_degraded() {
        when(bankClient.questionsSample(anyString(), any(), any(), any()))
                .thenThrow(new RuntimeException("feign down"));

        InterviewService.PreparedStart prepared =
                interviewService.prepareStart(1L, new InterviewStartReq("java", null, 2));
        assertThat(prepared.rounds()).isEqualTo(2);
        verify(recordMapper).insert(any(InterviewRecord.class));
    }

    @Test
    void start_stream_should_emit_delta_done_and_persist_first_question() {
        when(bankClient.questionsSample(anyString(), any(), any(), any()))
                .thenReturn(QuestionSampleResult.ok(List.of(), true));
        InterviewService.PreparedStart prepared =
                interviewService.prepareStart(1L, new InterviewStartReq("java", null, 3));
        when(upstream.stream(anyList(), any())).thenAnswer(inv -> {
            Consumer<String> onDelta = inv.getArgument(1);
            onDelta.accept("请介绍线程池");
            onDelta.accept("的核心参数");
            return new AiUpstreamClient.StreamAnswer("请介绍线程池的核心参数", 50L, 60L);
        });

        CollectingSink sink = new CollectingSink();
        interviewService.streamStart(prepared, sink);

        assertThat(sink.events).containsExactly("delta", "delta", "done");
        Object done = sink.donePayload;
        assertThat(done.toString()).contains("sessionId=88").contains("rounds=3")
                .contains("请介绍线程池的核心参数");
        verify(messageMapper).insert(argThat((ChatMessage m) ->
                ChatMessage.ROLE_ASSISTANT.equals(m.getRole())));
    }

    // ---- I9 失败补偿与配额时序（rev-qual F8） ----

    @Test
    void start_should_not_consume_quota_when_params_invalid() {
        assertThatThrownBy(() -> interviewService.prepareStart(1L,
                new InterviewStartReq(" ", 2, 5)))
                .isInstanceOf(BizException.class);
        // 确定性校验（A1101）失败路径不烧面试额度
        verify(quotaService, never()).consume(anyLong(), any());
    }

    @Test
    void start_stream_upstream_failure_should_release_quota_and_discard_orphan_session() {
        when(bankClient.questionsSample(anyString(), any(), any(), any()))
                .thenReturn(QuestionSampleResult.ok(List.of(), true));
        InterviewService.PreparedStart prepared =
                interviewService.prepareStart(1L, new InterviewStartReq("java", null, 3));
        when(upstream.stream(anyList(), any())).thenThrow(new UpstreamException("boom"));

        CollectingSink sink = new CollectingSink();
        interviewService.streamStart(prepared, sink);

        assertThat(sink.events).containsExactly("error");
        assertThat(sink.errorCode).isEqualTo("A5201");
        // 未产出任何内容 → 当次面试额度退还 + 孤儿会话/记录清理（可重新开面）
        verify(quotaService).release(1L, QuotaService.QuotaType.INTERVIEW);
        verify(recordMapper).delete(any());
        verify(sessionMapper).deleteById(88L);
        verify(messageMapper, never()).insert(argThat((ChatMessage m) ->
                ChatMessage.ROLE_ASSISTANT.equals(m.getRole())));
    }

    // ---- I10 ----

    @Test
    void reply_should_reject_when_round_already_claimed_by_concurrent_reply() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 2));
        when(recordMapper.selectOne(any())).thenReturn(record(2));
        when(messageMapper.selectCount(any())).thenReturn(1L);
        // rev-sec C5：第 2 轮应答权已被并发 reply 认领 → A3101（不落 user 消息）
        org.mockito.Mockito.when(replyGuard.tryClaim(eq(88L), eq(2))).thenReturn(false);

        assertThatThrownBy(() -> interviewService.prepareReply(1L, 88L, "我的回答"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));
        verify(messageMapper, never()).insert(any(ChatMessage.class));
        // reply 不消耗配额（A5101 在 I10 不可达，rev-style A1 口径）
        verify(quotaService, never()).consume(anyLong(), any());
    }

    @Test
    void reply_stream_should_release_round_claim_on_completion() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 1));
        when(recordMapper.selectOne(any())).thenReturn(record(1));
        when(messageMapper.selectCount(any())).thenReturn(1L);
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(upstream.stream(anyList(), any()))
                .thenReturn(new AiUpstreamClient.StreamAnswer("点评：收尾不错。", 50L, 20L));

        InterviewService.PreparedReply prepared =
                interviewService.prepareReply(1L, 88L, "收尾回答");
        CollectingSink sink = new CollectingSink();
        interviewService.streamReply(prepared, sink);
        // 应答流结束释放本轮认领（answeringRound=currentRound+1=2；异常路径同样释放防 TTL 等待）
        verify(replyGuard).release(eq(88L), eq(2));
    }

    @Test
    void reply_should_reject_finished_or_foreign_session_with_a3101() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 2));
        when(recordMapper.selectOne(any())).thenReturn(record(2));
        // 全部轮次已答（assistant=3 > rounds=2）
        when(messageMapper.selectCount(any())).thenReturn(3L);
        assertThatThrownBy(() -> interviewService.prepareReply(1L, 88L, "我的回答"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));

        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(2L, 2));
        assertThatThrownBy(() -> interviewService.prepareReply(1L, 88L, "我的回答"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));
    }

    @Test
    void reply_should_reject_blank_content_and_rate_limit() {
        assertThatThrownBy(() -> interviewService.prepareReply(1L, 88L, "  "))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A1101));
        when(rateLimiter.tryAcquire(1L)).thenReturn(false);
        assertThatThrownBy(() -> interviewService.prepareReply(1L, 88L, "回答"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A5102));
    }

    @Test
    void reply_stream_should_parse_next_question_and_finish_on_last_round() throws Exception {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 2));
        when(recordMapper.selectOne(any())).thenReturn(record(3));
        // 已有 1 条 assistant（首问）→ 本轮回复后 completedRound=1，非末轮
        when(messageMapper.selectCount(any())).thenReturn(1L);
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(upstream.stream(anyList(), any())).thenAnswer(inv -> {
            Consumer<String> onDelta = inv.getArgument(1);
            onDelta.accept("点评：参数理解到位。\n问题：树化的触发条件是什么？");
            return new AiUpstreamClient.StreamAnswer("点评：参数理解到位。\n问题：树化的触发条件是什么？",
                    80L, 30L);
        });

        InterviewService.PreparedReply prepared =
                interviewService.prepareReply(1L, 88L, "corePoolSize 是……");
        assertThat(prepared.completedRound()).isEqualTo(1);
        assertThat(prepared.lastRound()).isFalse();

        CollectingSink sink = new CollectingSink();
        interviewService.streamReply(prepared, sink);
        // round=刚完成轮次 1、finished=false、nextQuestion 从「问题：」标记解析
        assertThat(sink.donePayload.toString()).contains("round=1")
                .contains("finished=false").contains("树化的触发条件");
    }

    @Test
    void reply_stream_last_round_should_be_finished_without_next_question() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 1));
        when(recordMapper.selectOne(any())).thenReturn(record(1));
        when(messageMapper.selectCount(any())).thenReturn(1L);
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(upstream.stream(anyList(), any())).thenAnswer(inv ->
                new AiUpstreamClient.StreamAnswer("点评：收尾不错。", 50L, 20L));

        InterviewService.PreparedReply prepared =
                interviewService.prepareReply(1L, 88L, "SRS 是间隔重复");
        assertThat(prepared.lastRound()).isTrue();

        CollectingSink sink = new CollectingSink();
        interviewService.streamReply(prepared, sink);
        assertThat(sink.donePayload.toString()).contains("finished=true").contains("nextQuestion=null");
    }

    @Test
    void reply_stream_should_send_error_event_on_upstream_failure() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 1));
        when(recordMapper.selectOne(any())).thenReturn(record(1));
        when(messageMapper.selectCount(any())).thenReturn(1L);
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(upstream.stream(anyList(), any())).thenThrow(new UpstreamException("boom"));

        CollectingSink sink = new CollectingSink();
        InterviewService.PreparedReply prepared =
                interviewService.prepareReply(1L, 88L, "回答");
        interviewService.streamReply(prepared, sink);
        assertThat(sink.events).containsExactly("error");
        assertThat(sink.errorCode).isEqualTo("A5201");
    }

    @Test
    void reply_stream_should_persist_partial_on_client_abort() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 1));
        when(recordMapper.selectOne(any())).thenReturn(record(1));
        when(messageMapper.selectCount(any())).thenReturn(1L);
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(upstream.stream(anyList(), any())).thenAnswer(inv -> {
            Consumer<String> onDelta = inv.getArgument(1);
            onDelta.accept("点评：部");
            throw new ClientAbortedException("断开", null);
        });

        CollectingSink sink = new CollectingSink();
        InterviewService.PreparedReply prepared =
                interviewService.prepareReply(1L, 88L, "回答");
        interviewService.streamReply(prepared, sink);
        assertThat(sink.completed).isTrue();
        verify(messageMapper).insert(argThat((ChatMessage m) -> "点评：部".equals(m.getContent())));
    }

    // ---- I11/I12 ----

    @Test
    void finish_should_score_async_and_report_done_with_scores() throws Exception {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 2));
        InterviewRecord record = record(2);
        record.setScores(null);
        when(recordMapper.selectOne(any())).thenReturn(record);
        // 评分转写：1 问 1 答
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg(1L, ChatMessage.ROLE_ASSISTANT, "请介绍 HashMap 扩容"),
                msg(2L, ChatMessage.ROLE_USER, "超过阈值翻倍，例如 16*0.75=12")));
        // 模型评分成功（JSON 输出）
        when(upstream.complete(anyList())).thenReturn(new AiUpstreamClient.SyncAnswer(
                "{\"dimensions\":[{\"name\":\"知识深度\",\"score\":85,\"comment\":\"准确\"},"
                        + "{\"name\":\"表达结构\",\"score\":75,\"comment\":\"\"},"
                        + "{\"name\":\"技术广度\",\"score\":70,\"comment\":\"\"},"
                        + "{\"name\":\"问题解决\",\"score\":80,\"comment\":\"\"}],"
                        + "\"overall\":79,\"summary\":\"整体良好\"}", 200L, 100L));

        InterviewFinishVO finish = interviewService.finish(1L, 88L);
        assertThat(finish.status()).isEqualTo("SCORING");
        verify(sessionMapper).updateById(argThat((ChatSession s) ->
                s.getStatus() == ChatSession.STATUS_FINISHED));
        // DIRECT executor：评分已同步落库
        verify(recordMapper).updateById(argThat((InterviewRecord r) ->
                r.getScores() != null && r.getScores().contains("知识深度")
                        && r.getFinishedAt() != null));

        // I12 → DONE
        InterviewReportVO report = interviewService.report(1L, 88L);
        assertThat(report.status()).isEqualTo("DONE");
        assertThat(report.scores().overall()).isEqualTo(79);
        assertThat(report.summary()).isEqualTo("整体良好");
    }

    @Test
    void finish_scoring_should_degrade_to_heuristic_when_upstream_down() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 2));
        InterviewRecord record = record(2);
        record.setScores(null);
        when(recordMapper.selectOne(any())).thenReturn(record);
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg(1L, ChatMessage.ROLE_ASSISTANT, "请介绍 HashMap 扩容"),
                msg(2L, ChatMessage.ROLE_USER, "超过阈值翻倍；1.树化 2.链表转红黑树，例如在长度为 8 时")));
        when(upstream.complete(anyList())).thenThrow(new UpstreamException("upstream down"));

        interviewService.finish(1L, 88L);

        ArgumentCaptor<InterviewRecord> captor = ArgumentCaptor.forClass(InterviewRecord.class);
        verify(recordMapper).updateById(captor.capture());
        // 降级：四维分值 + 显式「本地启发式评估」标注（熔断降级真实断言）
        assertThat(captor.getValue().getScores()).contains("知识深度").contains("overall");
        assertThat(captor.getValue().getSummary()).contains("上游不可用");
    }

    @Test
    void report_should_return_scoring_when_scores_absent_and_reject_foreign() {
        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(1L, 2));
        InterviewRecord record = record(2);
        record.setScores(null);
        when(recordMapper.selectOne(any())).thenReturn(record);
        assertThat(interviewService.report(1L, 88L).status()).isEqualTo("SCORING");

        when(sessionMapper.selectById(88L)).thenReturn(activeInterview(2L, 2));
        assertThatThrownBy(() -> interviewService.report(1L, 88L))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A3101));
    }

    @Test
    void extract_question_should_handle_missing_marker_and_blank_tail() {
        assertThat(InterviewService.extractQuestion("点评：好。\n问题：什么是树化？"))
                .isEqualTo("什么是树化？");
        assertThat(InterviewService.extractQuestion("只有点评，没有问题标记")).isNull();
        assertThat(InterviewService.extractQuestion("点评：好。\n问题：   ")).isNull();
        assertThat(InterviewService.extractQuestion(null)).isNull();
        // 多标记取最后一个
        assertThat(InterviewService.extractQuestion("问题：旧的\n点评：好\n问题：新的？"))
                .isEqualTo("新的？");
    }

    @Test
    void transcript_should_pair_question_with_following_answer_and_pad_missing() {
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg(1L, ChatMessage.ROLE_ASSISTANT, "问题1"),
                msg(2L, ChatMessage.ROLE_USER, "回答1"),
                msg(3L, ChatMessage.ROLE_ASSISTANT, "问题2")));
        List<ScoringService.QaPair> transcript = interviewService.buildTranscript(88L);
        assertThat(transcript).hasSize(2);
        assertThat(transcript.get(0).question()).isEqualTo("问题1");
        assertThat(transcript.get(0).answer()).isEqualTo("回答1");
        assertThat(transcript.get(1).answer()).isEqualTo("（未作答）");
    }

    // ---- helpers ----

    private static ChatSession activeInterview(long userId, int rounds) {
        ChatSession session = new ChatSession();
        session.setId(88L);
        session.setUserId(userId);
        session.setType(ChatSession.TYPE_INTERVIEW);
        session.setTitle("模拟面试·java");
        session.setPositionCode("java");
        session.setStatus(ChatSession.STATUS_ACTIVE);
        return session;
    }

    private static InterviewRecord record(int rounds) {
        InterviewRecord record = new InterviewRecord();
        record.setId(10L);
        record.setSessionId(88L);
        record.setUserId(1L);
        record.setPositionCode("java");
        record.setDifficulty(2);
        record.setRounds(rounds);
        return record;
    }

    private static ChatMessage msg(long id, String role, String content) {
        ChatMessage m = new ChatMessage();
        m.setId(id);
        m.setSessionId(88L);
        m.setRole(role);
        m.setContent(content);
        return m;
    }
}
