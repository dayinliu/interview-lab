package com.interviewlab.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.ai.controller.StreamSink;
import com.interviewlab.ai.dto.InterviewFinishVO;
import com.interviewlab.ai.dto.InterviewReportVO;
import com.interviewlab.ai.dto.InterviewReplyDoneVO;
import com.interviewlab.ai.dto.InterviewScoresVO;
import com.interviewlab.ai.dto.InterviewStartDoneVO;
import com.interviewlab.ai.dto.InterviewStartReq;
import com.interviewlab.ai.entity.ChatMessage;
import com.interviewlab.ai.entity.ChatSession;
import com.interviewlab.ai.entity.InterviewRecord;
import com.interviewlab.ai.integration.AiUpstreamClient;
import com.interviewlab.ai.integration.ClientAbortedException;
import com.interviewlab.ai.integration.PromptMessage;
import com.interviewlab.ai.integration.UpstreamException;
import com.interviewlab.ai.mapper.ChatMessageMapper;
import com.interviewlab.ai.mapper.ChatSessionMapper;
import com.interviewlab.ai.mapper.InterviewRecordMapper;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.dto.LearningSummaryDTO;
import com.interviewlab.api.contract.dto.QuestionSampleResult;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.api.contract.dto.WeakCategoryDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * 模拟面试服务（05 I9~I12）：开面（SSE 首问）→ 多轮应答（SSE 点评+下一问）
 * → 结束（异步评分 SCORING）→ 报告（SCORING/DONE 轮询）。
 *
 * <p><b>轮次推进</b>：assistant 消息数 = 当前轮次（每轮恰好一条 assistant 提问）；
 * 计划轮数答完后 reply 拒绝（A3101），finish 触发异步评分（reports 状态由
 * scores 列派生）。并发 reply 经 {@link InterviewReplyGuard} 按轮认领互斥
 * （rev-sec C5：assistant 计数 check-then-act 竞窗防护）。出题大纲 plan 由
 * B32 真实抽样构建（岗位+难度锚定真实题源，bank 降级 → 大纲缺省但面试继续）；
 * 评分注入 L18 用户弱项摘要（降级跳过）。</p>
 *
 * <p><b>配额与失败补偿（rev-qual F8 修复）</b>：一场 = 1 次面试配额，在参数校验
 * 全部通过后消耗（A1101 失败路径不烧额度）；首问上游失败（A5201）→ 当次额度
 * 退还 + <b>本场会话/记录清理</b>（无任何 assistant 消息的孤儿会话不留存，用户
 * 可重新开面）；客户端中断（已落库部分首问）不退不清理（口径见类注）。注：
 * A5101 仅在 I9（开面）可达——I10 reply 不消耗配额（rev-style A1 口径登记）。</p>
 */
@Service
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);

    /** 复用 chat 内容上限（I10 {content} 同 ≤2000 字语义）。 */
    public static final int CONTENT_MAX_LENGTH = ChatService.CONTENT_MAX_LENGTH;

    /** 轮数边界（I9 rounds?=5）。 */
    static final int ROUNDS_MIN = 1;
    static final int ROUNDS_MAX = 10;
    static final int ROUNDS_DEFAULT = 5;

    /** 难度边界（1 简单 / 2 中等 / 3 困难，默认 2）。 */
    static final int DIFFICULTY_DEFAULT = 2;

    private static final String QUESTION_MARKER = "问题：";

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final InterviewRecordMapper recordMapper;
    private final AiUpstreamClient upstream;
    private final QuotaService quotaService;
    private final AiRateLimiter rateLimiter;
    private final BankInternalClient bankClient;
    private final LearningInternalClient learningClient;
    private final ScoringService scoringService;
    private final InterviewReplyGuard replyGuard;
    private final AiServiceProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /** 评分异步执行器（I11 SCORING 语义；构造器注入便于测试直跑）。 */
    private final Executor scoringExecutor;

    public InterviewService(ChatSessionMapper sessionMapper, ChatMessageMapper messageMapper,
                            InterviewRecordMapper recordMapper, AiUpstreamClient upstream,
                            QuotaService quotaService, AiRateLimiter rateLimiter,
                            BankInternalClient bankClient, LearningInternalClient learningClient,
                            ScoringService scoringService, InterviewReplyGuard replyGuard,
                            AiServiceProperties properties,
                            Executor scoringExecutor) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.recordMapper = recordMapper;
        this.upstream = upstream;
        this.quotaService = quotaService;
        this.rateLimiter = rateLimiter;
        this.bankClient = bankClient;
        this.learningClient = learningClient;
        this.scoringService = scoringService;
        this.replyGuard = replyGuard;
        this.properties = properties;
        this.scoringExecutor = scoringExecutor;
    }

    // ==================== I9 开面 ====================

    /** I9 prepare（开流前）：校验 → 限流 → 面试配额 → plan → 建会话与报告行。 */
    public record PreparedStart(long sessionId, long userId, long recordId, int rounds,
                                List<PromptMessage> prompt) {
    }

    public PreparedStart prepareStart(long userId, InterviewStartReq req) {
        if (!properties.isEnabled()
                || properties.getUpstream().getApiKey() == null
                || properties.getUpstream().getApiKey().isBlank()) {
            throw new BizException(ErrorCode.A2101);
        }
        String positionCode = req.positionCode() == null ? "" : req.positionCode().trim();
        if (positionCode.isEmpty() || positionCode.length() > 20) {
            throw new BizException(ErrorCode.A1101, "positionCode 不能为空（≤20 字符）");
        }
        int difficulty = req.difficulty() == null ? DIFFICULTY_DEFAULT : req.difficulty();
        if (difficulty < 1 || difficulty > 3) {
            throw new BizException(ErrorCode.A1101, "difficulty 仅支持 1 简单 / 2 中等 / 3 困难");
        }
        int rounds = req.rounds() == null ? ROUNDS_DEFAULT : req.rounds();
        if (rounds < ROUNDS_MIN || rounds > ROUNDS_MAX) {
            throw new BizException(ErrorCode.A1101,
                    "rounds 仅支持 " + ROUNDS_MIN + "~" + ROUNDS_MAX);
        }
        if (!rateLimiter.tryAcquire(userId)) {
            throw new BizException(ErrorCode.A5102,
                    ErrorCode.A5102.getDefaultMessage(), rateLimiter.retryAfterSecondsToNextMinute());
        }
        // 一场 = 1 次面试配额（05 I9），耗尽 → A5101（Retry-After 次日 0 点）
        quotaService.consume(userId, QuotaService.QuotaType.INTERVIEW);

        String planJson = buildPlan(positionCode, difficulty, rounds);
        String weakContext = buildWeakContext(userId);

        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setType(ChatSession.TYPE_INTERVIEW);
        session.setTitle("模拟面试·" + positionCode);
        session.setPositionCode(positionCode);
        session.setStatus(ChatSession.STATUS_ACTIVE);
        sessionMapper.insert(session);

        InterviewRecord record = new InterviewRecord();
        record.setSessionId(session.getId());
        record.setUserId(userId);
        record.setPositionCode(positionCode);
        record.setDifficulty(difficulty);
        record.setRounds(rounds);
        record.setPlan(planJson);
        recordMapper.insert(record);

        List<PromptMessage> prompt = firstQuestionPrompt(session.getId(), positionCode,
                difficulty, rounds, planJson, weakContext);
        log.info("[Interview] 开面就绪 userId={} sessionId={} rounds={} position={}",
                userId, session.getId(), rounds, positionCode);
        return new PreparedStart(session.getId(), userId, record.getId(), rounds, prompt);
    }

    /** I9 流式首问：delta 透传 → 落 assistant 消息 → done{sessionId,interviewId,rounds,firstQuestion}。 */
    public void streamStart(PreparedStart prepared, StreamSink sink) {
        StringBuilder aggregated = new StringBuilder();
        try {
            AiUpstreamClient.StreamAnswer answer = upstream.stream(prepared.prompt(),
                    delta -> {
                        aggregated.append(delta);
                        sink.sendDelta(delta);
                    });
            insertMessage(prepared.sessionId(), ChatMessage.ROLE_ASSISTANT, answer.content());
            sink.sendDone(new InterviewStartDoneVO(prepared.sessionId(), prepared.recordId(),
                    prepared.rounds(), answer.content()));
            sink.complete();
        } catch (ClientAbortedException e) {
            // 部分首问已产出并落库 → 会话保留，配额不退（退款口径见类注）
            persistPartial(prepared.sessionId(), aggregated);
            sink.complete();
        } catch (UpstreamException e) {
            log.warn("[Interview] 首问上游失败 sessionId={} msg={}", prepared.sessionId(), e.getMessage());
            // 未产出任何内容 → 当次面试额度退还 + 孤儿会话/记录清理（用户可直接重新开面）
            quotaService.release(prepared.userId(), QuotaService.QuotaType.INTERVIEW);
            discardSession(prepared.sessionId());
            sink.sendError(ErrorCode.A5201.getCode(), ErrorCode.A5201.getDefaultMessage());
            sink.complete();
        } catch (RuntimeException e) {
            log.error("[Interview] 首问未预期异常 sessionId={}", prepared.sessionId(), e);
            sink.sendError(ErrorCode.G9901.getCode(), ErrorCode.G9901.getDefaultMessage());
            sink.complete();
        }
    }

    /** 上游失败补偿：删除无 assistant 消息的孤儿会话与面试记录（best-effort，失败仅 WARN）。 */
    private void discardSession(long sessionId) {
        try {
            recordMapper.delete(new QueryWrapper<InterviewRecord>().eq("session_id", sessionId));
            sessionMapper.deleteById(sessionId);
        } catch (Exception e) {
            log.warn("[Interview] 孤儿会话清理失败 sessionId={}: {}", sessionId, e.toString());
        }
    }

    // ==================== I10 应答 ====================

    /** I10 prepare：会话归属/类型/轮次校验（A3101）→ 轮次认领 → 落 user 消息 → 组转写 prompt。 */
    public record PreparedReply(long sessionId, int completedRound, int rounds,
                                boolean lastRound, int answeringRound, List<PromptMessage> prompt) {
    }

    public PreparedReply prepareReply(long userId, long sessionId, String rawContent) {
        requireAiEnabled();
        String content = rawContent == null ? "" : rawContent.trim();
        if (content.isEmpty() || content.length() > CONTENT_MAX_LENGTH) {
            throw new BizException(ErrorCode.A1101,
                    "AI 请求内容为空或超长（1~" + CONTENT_MAX_LENGTH + " 字）");
        }
        if (!rateLimiter.tryAcquire(userId)) {
            throw new BizException(ErrorCode.A5102,
                    ErrorCode.A5102.getDefaultMessage(), rateLimiter.retryAfterSecondsToNextMinute());
        }
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || session.getStatus() != ChatSession.STATUS_ACTIVE
                || !session.getUserId().equals(userId)
                || !ChatSession.TYPE_INTERVIEW.equals(session.getType())) {
            throw new BizException(ErrorCode.A3101);
        }
        InterviewRecord record = recordBySession(sessionId);
        if (record == null) {
            throw new BizException(ErrorCode.A3101);
        }
        int currentRound = assistantCount(sessionId);
        if (currentRound > record.getRounds()) {
            throw new BizException(ErrorCode.A3101, "全部轮次已应答，请调用 finish 生成报告");
        }
        // 并发轮次认领（rev-sec C5）：assistant 计数 check-then-act 竞窗下，同轮并发
        // reply 可双双通过校验超轮；按轮 SETNX 认领互斥，后到者 A3101（reply 不消耗
        // 配额，A5101 在 I10 不可达——rev-style A1 口径）
        int answeringRound = currentRound + 1;
        if (!replyGuard.tryClaim(sessionId, answeringRound)) {
            throw new BizException(ErrorCode.A3101, "该轮已有应答进行中，请稍候");
        }
        try {
            insertMessage(sessionId, ChatMessage.ROLE_USER, content);
            // 末轮判定：正在应答第 rounds 轮（currentRound == rounds）→ 本轮后答毕
            boolean lastRound = currentRound >= record.getRounds();
            List<PromptMessage> prompt = replyPrompt(sessionId, record, currentRound, lastRound);
            return new PreparedReply(sessionId, currentRound, record.getRounds(), lastRound,
                    answeringRound, prompt);
        } catch (RuntimeException e) {
            replyGuard.release(sessionId, answeringRound);
            throw e;
        }
    }

    /** I10 流式：点评+下一问 → done{round,finished,nextQuestion?}（nextQuestion 按「问题：」标记解析）。 */
    public void streamReply(PreparedReply prepared, StreamSink sink) {
        StringBuilder aggregated = new StringBuilder();
        try {
            AiUpstreamClient.StreamAnswer answer = upstream.stream(prepared.prompt(),
                    delta -> {
                        aggregated.append(delta);
                        sink.sendDelta(delta);
                    });
            insertMessage(prepared.sessionId(), ChatMessage.ROLE_ASSISTANT, answer.content());
            String nextQuestion = prepared.lastRound() ? null
                    : extractQuestion(aggregated.toString());
            // round = 刚完成的轮次（本轮应答前 assistant 数即本轮号；J6 进度语义）
            sink.sendDone(new InterviewReplyDoneVO(prepared.completedRound(),
                    prepared.lastRound(), nextQuestion));
            sink.complete();
        } catch (ClientAbortedException e) {
            persistPartial(prepared.sessionId(), aggregated);
            sink.complete();
        } catch (UpstreamException e) {
            log.warn("[Interview] 应答上游失败 sessionId={} msg={}", prepared.sessionId(), e.getMessage());
            sink.sendError(ErrorCode.A5201.getCode(), ErrorCode.A5201.getDefaultMessage());
            sink.complete();
        } catch (RuntimeException e) {
            log.error("[Interview] 应答未预期异常 sessionId={}", prepared.sessionId(), e);
            sink.sendError(ErrorCode.G9901.getCode(), ErrorCode.G9901.getDefaultMessage());
            sink.complete();
        } finally {
            // 轮次认领释放（正常/异常均释放；Redis 不可用时 TTL 自愈）
            replyGuard.release(prepared.sessionId(), prepared.answeringRound());
        }
    }

    /**
     * I10 流任务被有界执行器拒绝（队列满，rev-sec S3）时的收尾：释放轮次认领
     * → error 事件 → 关流（连接未产生 delta，可直接关闭不吊客户端）。
     */
    public void onReplyDispatchRejected(PreparedReply prepared, StreamSink sink) {
        replyGuard.release(prepared.sessionId(), prepared.answeringRound());
        sink.sendError(ErrorCode.G9901.getCode(), "服务繁忙，请稍后重试");
        sink.complete();
    }

    // ==================== I11 结束（异步评分） ====================

    /** I11：会话置已结束；scores 缺失 → 异步评分返回 SCORING，已有 → 返回 DONE（幂等重入）。 */
    public InterviewFinishVO finish(long userId, long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(userId)
                || !ChatSession.TYPE_INTERVIEW.equals(session.getType())) {
            throw new BizException(ErrorCode.A3101);
        }
        InterviewRecord record = recordBySession(sessionId);
        if (record == null) {
            throw new BizException(ErrorCode.A3101);
        }
        if (session.getStatus() != ChatSession.STATUS_FINISHED) {
            session.setStatus(ChatSession.STATUS_FINISHED);
            sessionMapper.updateById(session);
        }
        if (record.getScores() == null || record.getScores().isBlank()) {
            triggerScoring(sessionId);
            log.info("[Interview] finish 触发异步评分 sessionId={} recordId={}", sessionId, record.getId());
            return new InterviewFinishVO(record.getId(), "SCORING");
        }
        return new InterviewFinishVO(record.getId(), "DONE");
    }

    // ==================== I12 报告 ====================

    /** I12：SCORING（评分中）或 DONE（含四维 scores + summary），非本人/不存在 → A3101。 */
    public InterviewReportVO report(long userId, long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(userId)
                || !ChatSession.TYPE_INTERVIEW.equals(session.getType())) {
            throw new BizException(ErrorCode.A3101);
        }
        InterviewRecord record = recordBySession(sessionId);
        if (record == null) {
            throw new BizException(ErrorCode.A3101);
        }
        if (record.getScores() == null || record.getScores().isBlank()) {
            return new InterviewReportVO("SCORING", null, null);
        }
        try {
            InterviewScoresVO scores = objectMapper.readValue(record.getScores(),
                    InterviewScoresVO.class);
            return new InterviewReportVO("DONE", scores, record.getSummary());
        } catch (Exception e) {
            log.error("[Interview] 报告 scores JSON 解析失败 sessionId={}", sessionId, e);
            // 落库数据损坏属系统内部错误（G9901 500，不静默伪造成 SCORING）
            throw new BizException(ErrorCode.G9901);
        }
    }

    // ==================== 内部 ====================

    private void requireAiEnabled() {
        if (!properties.isEnabled()
                || properties.getUpstream().getApiKey() == null
                || properties.getUpstream().getApiKey().isBlank()) {
            throw new BizException(ErrorCode.A2101);
        }
    }

    /**
     * 出题大纲（B32 真实抽样：岗位+难度锚定题源，rounds 条；不足/降级 → 缺省轮次主题）。
     * 返回 JSON 字符串 [{"round":1,"topic":"…","angle":"…"}]。
     */
    private String buildPlan(String positionCode, int difficulty, int rounds) {
        List<PlanItem> plan = new ArrayList<>();
        try {
            QuestionSampleResult result = bankClient.questionsSample(positionCode, null,
                    difficulty, rounds);
            if (result != null && result.isSuccess() && result.getData() != null) {
                int round = 1;
                for (QuestionSnapDTO snap : result.getData()) {
                    if (round > rounds) {
                        break;
                    }
                    plan.add(new PlanItem(round, snap.title(),
                            snap.categoryName() == null ? "综合" : snap.categoryName()));
                    round++;
                }
            }
        } catch (Exception e) {
            log.warn("[Interview] B32 抽样降级 position={}（大纲缺省，面试继续）: {}",
                    positionCode, e.toString());
        }
        for (int round = plan.size() + 1; round <= rounds; round++) {
            plan.add(new PlanItem(round, "岗位综合能力评估", positionCode));
        }
        try {
            return objectMapper.writeValueAsString(plan);
        } catch (Exception e) {
            return "[]";
        }
    }

    private record PlanItem(int round, String topic, String angle) {
    }

    /** L18 弱项摘要注入（降级跳过；≤3 项）。 */
    private String buildWeakContext(long userId) {
        try {
            Result<LearningSummaryDTO> result = learningClient.summary(userId);
            if (result != null && result.isSuccess() && result.getData() != null
                    && result.getData().weakCategories() != null
                    && !result.getData().weakCategories().isEmpty()) {
                StringBuilder weak = new StringBuilder("候选人近期薄弱知识点：");
                List<WeakCategoryDTO> weakCategories = result.getData().weakCategories();
                for (int i = 0; i < Math.min(3, weakCategories.size()); i++) {
                    WeakCategoryDTO category = weakCategories.get(i);
                    weak.append(i > 0 ? "、" : "").append(category.name());
                }
                weak.append("（可在提问中适当侧重）。");
                return weak.toString();
            }
        } catch (Exception e) {
            log.warn("[Interview] L18 弱项摘要降级 userId={}（跳过注入）: {}", userId, e.toString());
        }
        return "";
    }

    /** 首问 prompt：面试官人设 + 岗位/难度/大纲/弱项 + 只输出问题文本。 */
    private List<PromptMessage> firstQuestionPrompt(long sessionId, String positionCode,
                                                    int difficulty, int rounds, String planJson,
                                                    String weakContext) {
        String difficultyText = switch (difficulty) {
            case 1 -> "简单";
            case 3 -> "困难";
            default -> "中等";
        };
        String system = "你是一位资深技术面试官，对候选人进行岗位 " + positionCode + "（难度 " + difficultyText
                + "）的模拟面试，共 " + rounds + " 轮。出题大纲：" + planJson + "。" + weakContext
                + " 本轮是第 1 轮。只输出面试问题本身（简体中文，60 字内，聚焦一个知识点），"
                + "不要输出任何前缀、编号或解释。";
        List<PromptMessage> messages = new ArrayList<>();
        messages.add(PromptMessage.system(system));
        messages.add(PromptMessage.user("请开始第 1 轮提问。"));
        return messages;
    }

    /** 应答 prompt：完整转写 + 点评/问题输出协议。 */
    private List<PromptMessage> replyPrompt(long sessionId, InterviewRecord record,
                                            int currentRound, boolean lastRound) {
        List<ChatMessage> history = messageMapper.selectList(new QueryWrapper<ChatMessage>()
                .eq("session_id", sessionId)
                .orderByAsc("id"));
        String difficultyText = switch (record.getDifficulty() == null ? 2 : record.getDifficulty()) {
            case 1 -> "简单";
            case 3 -> "困难";
            default -> "中等";
        };
        StringBuilder system = new StringBuilder(
                "你是资深技术面试官（岗位 " + record.getPositionCode() + "，难度 " + difficultyText
                        + "，共 " + record.getRounds() + " 轮）。以下是面试转写，刚收到第 "
                        + (currentRound + 1) + " 轮候选人的作答。");
        if (lastRound) {
            system.append("这是最后一轮：只输出一句点评（≤80 字），格式以「点评：」开头，不要提问。");
        } else {
            system.append("请输出两段：第一段以「点评：」开头评价本轮作答（≤80 字）；"
                    + "第二段以下一轮新问题，格式以「问题：」开头（60 字内）。只输出这两行。");
        }
        List<PromptMessage> messages = new ArrayList<>();
        messages.add(PromptMessage.system(system.toString()));
        for (ChatMessage message : history) {
            if (ChatMessage.ROLE_ASSISTANT.equals(message.getRole())) {
                messages.add(PromptMessage.assistant(message.getContent()));
            } else if (ChatMessage.ROLE_USER.equals(message.getRole())) {
                messages.add(PromptMessage.user(message.getContent()));
            }
        }
        return messages;
    }

    /** 从聚合文本解析下一问（最后一个「问题：」标记之后；无标记 → null，契约允许缺省）。 */
    static String extractQuestion(String text) {
        if (text == null) {
            return null;
        }
        int idx = text.lastIndexOf(QUESTION_MARKER);
        if (idx < 0) {
            return null;
        }
        String question = text.substring(idx + QUESTION_MARKER.length()).trim();
        return question.isEmpty() ? null : question;
    }

    /** 异步评分（I11）：转写 → ScoringService（永不抛出）→ scores/summary/finished_at 落库。 */
    private void triggerScoring(long sessionId) {
        scoringExecutor.execute(() -> {
            try {
                InterviewRecord record = recordBySession(sessionId);
                if (record == null || (record.getScores() != null && !record.getScores().isBlank())) {
                    return; // 幂等：已评分或报告缺失
                }
                List<ScoringService.QaPair> transcript = buildTranscript(sessionId);
                ScoringService.ScoreOutcome outcome = scoringService.score(record.getPositionCode(),
                        transcript);
                record.setScores(objectMapper.writeValueAsString(outcome.scores()));
                record.setSummary(outcome.summary());
                record.setFinishedAt(LocalDateTime.now());
                recordMapper.updateById(record);
                log.info("[Interview] 评分完成 sessionId={} overall={}",
                        sessionId, outcome.scores().overall());
            } catch (Exception e) {
                // 评分任务兜底（ScoringService 承诺不抛出，此处防御性兜底避免线程死亡）
                log.error("[Interview] 评分任务异常 sessionId={}", sessionId, e);
            }
        });
    }

    /** 转写 → 问答对（assistant=问题，user=其后的作答；缺 answer 以「（未作答）」补位）。 */
    List<ScoringService.QaPair> buildTranscript(long sessionId) {
        List<ChatMessage> history = messageMapper.selectList(new QueryWrapper<ChatMessage>()
                .eq("session_id", sessionId)
                .orderByAsc("id"));
        List<ScoringService.QaPair> pairs = new ArrayList<>();
        String pendingQuestion = null;
        for (ChatMessage message : history) {
            switch (message.getRole()) {
                case ChatMessage.ROLE_ASSISTANT -> {
                    if (pendingQuestion != null) {
                        pairs.add(new ScoringService.QaPair(pendingQuestion, "（未作答）"));
                    }
                    pendingQuestion = message.getContent();
                }
                case ChatMessage.ROLE_USER -> {
                    pairs.add(new ScoringService.QaPair(
                            pendingQuestion == null ? "（开场）" : pendingQuestion,
                            message.getContent()));
                    pendingQuestion = null;
                }
                default -> {
                    // system 不入转写
                }
            }
        }
        if (pendingQuestion != null) {
            pairs.add(new ScoringService.QaPair(pendingQuestion, "（未作答）"));
        }
        return pairs;
    }

    private InterviewRecord recordBySession(long sessionId) {
        return recordMapper.selectOne(new QueryWrapper<InterviewRecord>()
                .eq("session_id", sessionId));
    }

    private int assistantCount(long sessionId) {
        return Math.toIntExact(messageMapper.selectCount(new QueryWrapper<ChatMessage>()
                .eq("session_id", sessionId)
                .eq("role", ChatMessage.ROLE_ASSISTANT)));
    }

    private ChatMessage insertMessage(long sessionId, String role, String content) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content);
        messageMapper.insert(message);
        return message;
    }

    /** 中断路径落库已生成部分（05 §3）。 */
    private void persistPartial(long sessionId, StringBuilder aggregated) {
        String partial = aggregated == null ? "" : aggregated.toString();
        if (!partial.isBlank()) {
            insertMessage(sessionId, ChatMessage.ROLE_ASSISTANT, partial);
            log.info("[Interview] 已落库中断部分生成内容 sessionId={} len={}", sessionId, partial.length());
        }
    }
}
