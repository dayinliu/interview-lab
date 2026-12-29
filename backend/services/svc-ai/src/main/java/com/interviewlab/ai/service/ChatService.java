package com.interviewlab.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.ai.controller.StreamSink;
import com.interviewlab.ai.dto.ChatDoneVO;
import com.interviewlab.ai.dto.ChatStreamReq;
import com.interviewlab.ai.dto.ChatSyncVO;
import com.interviewlab.ai.dto.MessageVO;
import com.interviewlab.ai.dto.ModelVO;
import com.interviewlab.ai.dto.SessionCreateReq;
import com.interviewlab.ai.dto.SessionVO;
import com.interviewlab.ai.entity.ChatMessage;
import com.interviewlab.ai.entity.ChatSession;
import com.interviewlab.ai.integration.AiUpstreamClient;
import com.interviewlab.ai.integration.ClientAbortedException;
import com.interviewlab.ai.integration.PromptMessage;
import com.interviewlab.ai.integration.UpstreamException;
import com.interviewlab.ai.mapper.ChatMessageMapper;
import com.interviewlab.ai.mapper.ChatSessionMapper;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 问答服务（05 I1~I8）：会话管理 + SSE 流式/同步问答编排。
 *
 * <p><b>开流前判定</b>（05 §3）：AI 未开放（A2101）、内容校验（A1101）、热点限流
 * （A5102）、会话/题目校验（A3101/B3101）、配额耗尽（A5101）全部在 prepare 阶段
 * （emitter 建立前）以标准 envelope 抛出，不开假流；上游失败发生在开流后 →
 * {@code event: error}（code=A5201）随后关流。<b>配额在全部确定性校验通过后、
 * 任何写副作用前消耗</b>（rev-arch F7：A3101/B3101 失败路径不再白耗当日额度）。</p>
 *
 * <p><b>配额退款口径（rev-qual F8 登记）</b>：上游失败（A5201）→ 当次 chat 额度
 * {@link QuotaService#release} 退还；客户端中断（已产出部分内容并落库）与上游
 * 成功后的异常不退（已产生真实 token 成本）。</p>
 *
 * <p><b>题目上下文注入</b>：questionId 经 B31 快照批量（svc-bank internal 只读），
 * 上下文含 title/difficulty/categoryName/positionCode（snap 契约不含题干，
 * 04 §3.2）；bank 降级（G5301）→ 上下文缺失不阻断问答（WARN + fail-open，
 * 与 04 §4「写入快照 fail-fast」的写路径语义区分）；题目不存在/下架 → B3101。</p>
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    /** I7/I8 内容上限（05 契约 ≤2000 字）。 */
    public static final int CONTENT_MAX_LENGTH = 2000;

    /** 注入上游的历史窗口（最近 20 条 = 10 轮，控制 token 成本）。 */
    static final int HISTORY_WINDOW = 20;

    /** 会话标题截断长度。 */
    static final int TITLE_SNIPPET_LENGTH = 30;

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final AiUpstreamClient upstream;
    private final QuotaService quotaService;
    private final AiRateLimiter rateLimiter;
    private final AiServiceProperties properties;
    private final BankInternalClient bankClient;

    public ChatService(ChatSessionMapper sessionMapper, ChatMessageMapper messageMapper,
                       AiUpstreamClient upstream, QuotaService quotaService,
                       AiRateLimiter rateLimiter, AiServiceProperties properties,
                       BankInternalClient bankClient) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.upstream = upstream;
        this.quotaService = quotaService;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.bankClient = bankClient;
    }

    // ==================== I1 模型信息 ====================

    /** I1 {model, configured}：configured = 功能开启且已注入上游 Key（不回显 Key）。 */
    public ModelVO modelInfo() {
        boolean configured = aiEnabled();
        return new ModelVO(properties.getUpstream().getModel(), configured);
    }

    // ==================== I3 会话列表 ====================

    /** I3 分页列表（更新时间倒序；已删除 status=0 不出现；type 白名单外 G0101）。 */
    public PageVO<SessionVO> listSessions(long userId, PageReq req, String type) {
        QueryWrapper<ChatSession> wrapper = new QueryWrapper<ChatSession>()
                .eq("user_id", userId)
                .ne("status", ChatSession.STATUS_DELETED);
        if (type != null && !type.isBlank()) {
            if (!ChatSession.TYPE_CHAT.equals(type) && !ChatSession.TYPE_INTERVIEW.equals(type)) {
                throw new BizException(ErrorCode.G0101, "type 仅支持 CHAT|INTERVIEW");
            }
            wrapper.eq("type", type);
        }
        wrapper.orderByDesc("updated_at");
        Page<ChatSession> page = sessionMapper.selectPage(new Page<>(req.getPage(), req.getSize()), wrapper);
        List<SessionVO> list = page.getRecords().stream()
                .map(s -> new SessionVO(s.getId(), s.getType(), s.getTitle(), s.getQuestionId(), s.getUpdatedAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), req);
    }

    // ==================== I4 建会话 ====================

    /** I4 {sessionId}；type 白名单外 G0101；INTERVIEW 必填 positionCode（A1101）；题目非法 B3101。 */
    public long createSession(long userId, SessionCreateReq req) {
        requireAiEnabled();
        if (!ChatSession.TYPE_CHAT.equals(req.type())
                && !ChatSession.TYPE_INTERVIEW.equals(req.type())) {
            throw new BizException(ErrorCode.G0101, "type 仅支持 CHAT|INTERVIEW");
        }
        if (ChatSession.TYPE_INTERVIEW.equals(req.type())
                && (req.positionCode() == null || req.positionCode().isBlank())) {
            throw new BizException(ErrorCode.A1101, "模拟面试会话必须指定 positionCode");
        }
        String title = "新会话";
        if (req.questionId() != null) {
            QuestionSnapDTO snap = validateQuestion(req.questionId());
            title = shorten(snap.title(), TITLE_SNIPPET_LENGTH);
        }
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setType(req.type());
        session.setTitle(title);
        session.setQuestionId(req.questionId());
        session.setPositionCode(req.positionCode());
        session.setStatus(ChatSession.STATUS_ACTIVE);
        sessionMapper.insert(session);
        return session.getId();
    }

    // ==================== I5 消息历史 ====================

    /** I5 消息列表（按 id 升序；非本人/不存在/已删 → A3101）。 */
    public List<MessageVO> messages(long userId, long sessionId) {
        requireOwnSession(userId, sessionId);
        return messageMapper.selectList(new QueryWrapper<ChatMessage>()
                        .eq("session_id", sessionId)
                        .orderByAsc("id"))
                .stream()
                .map(m -> new MessageVO(m.getId(), m.getRole(), m.getContent(), m.getCreatedAt()))
                .toList();
    }

    // ==================== I6 删除会话（幂等软删） ====================

    /** I6 幂等删除（status=0）；本人不存在/已删 → 200 幂等；他人会话 → A3101（防枚举不区分存在性）。 */
    public void deleteSession(long userId, long sessionId) {
        int updated = sessionMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<ChatSession>()
                        .eq("id", sessionId)
                        .eq("user_id", userId)
                        .ne("status", ChatSession.STATUS_DELETED)
                        .set("status", ChatSession.STATUS_DELETED));
        if (updated == 0) {
            Long owner = ownerOf(sessionId);
            if (owner != null && owner != userId) {
                // 数据隔离：他人会话与不存在同语义 404（05 §1 防枚举）
                throw new BizException(ErrorCode.A3101);
            }
        }
    }

    // ==================== I7/I8 问答 ====================

    /** prepare 产物：校验/配额/会话/上下文全部就绪，等待上游流式或同步调用。 */
    public record Prepared(ChatSession session, QuestionSnapDTO questionSnap,
                           List<PromptMessage> history, String content, long chatUsed) {
    }

    /**
     * I7/I8 共用前置（开流前）：校验 → 热点限流 → 会话/题目校验 → <b>配额</b>
     * → 落 user 消息 → 组装 prompt。所有语义错误在开流前以 envelope 抛出；
     * 配额消耗在全部确定性校验之后（失败路径不烧额度）、任何写副作用之前。
     */
    public Prepared prepareChat(long userId, ChatStreamReq req) {
        requireAiEnabled();
        String content = req.content() == null ? "" : req.content().trim();
        if (content.isEmpty() || content.length() > CONTENT_MAX_LENGTH) {
            throw new BizException(ErrorCode.A1101,
                    "AI 请求内容为空或超长（1~" + CONTENT_MAX_LENGTH + " 字）");
        }
        if (!rateLimiter.tryAcquire(userId)) {
            throw new BizException(ErrorCode.A5102,
                    ErrorCode.A5102.getDefaultMessage(), rateLimiter.retryAfterSecondsToNextMinute());
        }
        // 会话/题目为只读校验（无写副作用），先于配额——非法请求不消耗当日额度
        ChatSession session = null;
        if (req.sessionId() != null) {
            session = requireOwnSession(userId, req.sessionId());
            if (!ChatSession.TYPE_CHAT.equals(session.getType())
                    || session.getStatus() != ChatSession.STATUS_ACTIVE) {
                throw new BizException(ErrorCode.A3101, "会话不存在或已结束");
            }
        }
        QuestionSnapDTO snap = req.questionId() != null ? resolveQuestion(req.questionId()) : null;

        // 校验全部通过后才消耗配额（之后不再有任何可失败的业务校验）
        long chatUsed = quotaService.consume(userId, QuotaService.QuotaType.CHAT);
        if (session == null) {
            session = insertSession(userId, content, req.questionId());
        }
        touchSession(session, content);

        ChatMessage userMessage = insertMessage(session.getId(), ChatMessage.ROLE_USER, content, null, null);
        List<ChatMessage> recent = messageMapper.selectList(new QueryWrapper<ChatMessage>()
                .eq("session_id", session.getId())
                .orderByDesc("id")
                .last("LIMIT " + HISTORY_WINDOW));
        List<PromptMessage> history = toPromptHistory(recent);
        log.info("[Chat] 会话开流前就绪 userId={} sessionId={} questionId={} chatUsed={}",
                userId, session.getId(), req.questionId(), chatUsed);
        return new Prepared(session, snap, history, content, chatUsed);
    }

    /** I7 流式：delta 透传 → 落 assistant 消息 → done{sessionId,messageId,chatUsed} → 关流。 */
    public void streamChat(Prepared prepared, StreamSink sink) {
        StringBuilder aggregated = new StringBuilder();
        try {
            AiUpstreamClient.StreamAnswer answer = upstream.stream(prompt(prepared),
                    delta -> {
                        aggregated.append(delta);
                        sink.sendDelta(delta);
                    });
            ChatMessage saved = insertMessage(prepared.session().getId(), ChatMessage.ROLE_ASSISTANT,
                    answer.content(), answer.promptTokens(), answer.completionTokens());
            sink.sendDone(new ChatDoneVO(prepared.session().getId(), saved.getId(), prepared.chatUsed()));
            sink.complete();
        } catch (ClientAbortedException e) {
            // 05 §3：客户端中断 → 取消上游（回调链异常使 stream 读取中止）并落库已生成部分
            // 部分内容已产出（真实成本）→ 配额不退（退款口径见类注）
            persistPartial(prepared, aggregated);
            sink.complete();
        } catch (UpstreamException e) {
            log.warn("[Chat] 上游失败 sessionId={} deltaSent={} msg={}",
                    prepared.session().getId(), sink.deltaSent(), e.getMessage());
            // 上游失败未产出内容 → 当次额度退还（best-effort 补偿）
            quotaService.release(prepared.session().getUserId(), QuotaService.QuotaType.CHAT);
            sink.sendError(ErrorCode.A5201.getCode(), ErrorCode.A5201.getDefaultMessage());
            sink.complete();
        } catch (RuntimeException e) {
            log.error("[Chat] 流式问答未预期异常 sessionId={}", prepared.session().getId(), e);
            sink.sendError(ErrorCode.G9901.getCode(), ErrorCode.G9901.getDefaultMessage());
            sink.complete();
        }
    }

    /** I8 同步兜底：同前置，同步调用；上游失败 → 502 A5201 envelope（无假流）+ 退当次额度。 */
    public ChatSyncVO syncChat(long userId, ChatStreamReq req) {
        Prepared prepared = prepareChat(userId, req);
        try {
            AiUpstreamClient.SyncAnswer answer = upstream.complete(prompt(prepared));
            ChatMessage saved = insertMessage(prepared.session().getId(), ChatMessage.ROLE_ASSISTANT,
                    answer.content(), answer.promptTokens(), answer.completionTokens());
            log.info("[Chat] 同步问答完成 userId={} sessionId={} messageId={}",
                    userId, prepared.session().getId(), saved.getId());
            return new ChatSyncVO(prepared.session().getId(), answer.content(), prepared.chatUsed());
        } catch (ClientAbortedException e) {
            persistPartial(prepared, null);
            throw new BizException(ErrorCode.A5201);
        } catch (UpstreamException e) {
            quotaService.release(userId, QuotaService.QuotaType.CHAT);
            throw new BizException(ErrorCode.A5201);
        }
    }

    // ==================== 内部 ====================

    /** AI 功能总开关（A2101 判定源；I1 configured 同源）。 */
    boolean aiEnabled() {
        return properties.isEnabled()
                && properties.getUpstream().getApiKey() != null
                && !properties.getUpstream().getApiKey().isBlank();
    }

    private void requireAiEnabled() {
        if (!aiEnabled()) {
            throw new BizException(ErrorCode.A2101);
        }
    }

    private ChatSession requireOwnSession(long userId, long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        // 数据隔离 + 防枚举：不存在/已删/他人 一律 A3101（04 §4：question_id 仅溯源）
        if (session == null || session.getStatus() == ChatSession.STATUS_DELETED
                || !session.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.A3101);
        }
        return session;
    }

    /** 他人会话 id 反查（I6 幂等隔离判定专用）。 */
    private Long ownerOf(long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        return session != null ? session.getUserId() : null;
    }

    private ChatSession insertSession(long userId, String content, Long questionId) {
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setType(ChatSession.TYPE_CHAT);
        session.setTitle(shorten(content, TITLE_SNIPPET_LENGTH));
        session.setQuestionId(questionId);
        session.setStatus(ChatSession.STATUS_ACTIVE);
        sessionMapper.insert(session);
        return session;
    }

    /**
     * 题目合法性校验（存在且上架），非法 → B3101；bank 降级 → 返回 null（fail-open，
     * 上下文缺失不阻断，见类注释）；校验通过返回快照供上下文注入。
     */
    private QuestionSnapDTO resolveQuestion(long questionId) {
        QuestionSnapDTO snap = fetchSnap(questionId);
        if (snap == null) {
            return null;
        }
        if (snap.status() == null || snap.status() != 1) {
            throw new BizException(ErrorCode.B3101);
        }
        return snap;
    }

    /** I4 建会话路径的严格版：bank 降级视为题目不可确认 → B3101（写路径 fail-fast 语义）。 */
    private QuestionSnapDTO validateQuestion(long questionId) {
        QuestionSnapDTO snap = fetchSnap(questionId);
        if (snap == null || snap.status() == null || snap.status() != 1) {
            throw new BizException(ErrorCode.B3101);
        }
        return snap;
    }

    /** B31 快照批量查询；Result 非成功（降级 G5301 等）→ null。 */
    private QuestionSnapDTO fetchSnap(long questionId) {
        Result<List<QuestionSnapDTO>> result =
                bankClient.questionsBatch(String.valueOf(questionId));
        if (result == null || !result.isSuccess() || result.getData() == null
                || result.getData().isEmpty()) {
            if (result != null && result.isSuccess()) {
                // bank 正常应答但无此题 → 业务不存在
                throw new BizException(ErrorCode.B3101);
            }
            log.warn("[Chat] bank 快照查询降级 questionId={}（上下文缺失不阻断）", questionId);
            return null;
        }
        return result.getData().get(0);
    }

    private void touchSession(ChatSession session, String content) {
        // 首问刷新标题（快照式，不再随对话变化）
        if ("新会话".equals(session.getTitle())) {
            session.setTitle(shorten(content, TITLE_SNIPPET_LENGTH));
            sessionMapper.updateById(session);
        }
    }

    private ChatMessage insertMessage(long sessionId, String role, String content,
                                      Long promptTokens, Long completionTokens) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content);
        message.setPromptTokens(promptTokens == null ? null : promptTokens.intValue());
        message.setCompletionTokens(completionTokens == null ? null : completionTokens.intValue());
        messageMapper.insert(message);
        return message;
    }

    /** 历史消息 → prompt（desc 查询反转为 asc，system 角色不入历史）。 */
    private List<PromptMessage> toPromptHistory(List<ChatMessage> recentDesc) {
        List<PromptMessage> history = new ArrayList<>();
        for (int i = recentDesc.size() - 1; i >= 0; i--) {
            ChatMessage message = recentDesc.get(i);
            if (ChatMessage.ROLE_USER.equals(message.getRole())) {
                history.add(PromptMessage.user(message.getContent()));
            } else if (ChatMessage.ROLE_ASSISTANT.equals(message.getRole())) {
                history.add(PromptMessage.assistant(message.getContent()));
            }
        }
        return history;
    }

    /** 组装上游 prompt：system（人设 + 题目上下文）+ 历史（含当前 user 内容）。 */
    List<PromptMessage> prompt(Prepared prepared) {
        List<PromptMessage> messages = new ArrayList<>();
        StringBuilder system = new StringBuilder(
                "你是一位资深技术面试助教，用简体中文、以 Markdown 输出，回答准确、结构清晰、"
                        + "先给结论再展开，控制在 500 字以内。");
        QuestionSnapDTO snap = prepared.questionSnap();
        if (snap != null) {
            String difficulty = switch (snap.difficulty() == null ? 2 : snap.difficulty()) {
                case 1 -> "简单";
                case 3 -> "困难";
                default -> "中等";
            };
            system.append("用户正在学习题目《").append(snap.title()).append("》（岗位 ")
                    .append(snap.positionCode()).append("，难度 ").append(difficulty)
                    .append("，分类 ").append(snap.categoryName() == null ? "未知" : snap.categoryName())
                    .append("），请围绕该题目及其相关知识解答。");
        }
        messages.add(PromptMessage.system(system.toString()));
        messages.addAll(prepared.history());
        return messages;
    }

    /** 中断/异常路径落库已生成部分（05 §3），空内容不落。 */
    private void persistPartial(Prepared prepared, StringBuilder aggregated) {
        String partial = aggregated == null ? "" : aggregated.toString();
        if (!partial.isBlank()) {
            ChatMessage message = new ChatMessage();
            message.setSessionId(prepared.session().getId());
            message.setRole(ChatMessage.ROLE_ASSISTANT);
            message.setContent(partial);
            messageMapper.insert(message);
            log.info("[Chat] 已落库中断部分生成内容 sessionId={} len={}",
                    prepared.session().getId(), partial.length());
        }
    }

    private static String shorten(String text, int max) {
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max);
    }
}
