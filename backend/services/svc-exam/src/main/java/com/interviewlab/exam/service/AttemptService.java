package com.interviewlab.exam.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.exam.dto.AttemptBriefVO;
import com.interviewlab.exam.dto.AttemptDetailVO;
import com.interviewlab.exam.dto.AttemptStartVO;
import com.interviewlab.exam.dto.AbandonVO;
import com.interviewlab.exam.dto.ReportVO;
import com.interviewlab.exam.dto.SubmitVO;
import com.interviewlab.exam.entity.AttemptAnswer;
import com.interviewlab.exam.entity.ExamAttempt;
import com.interviewlab.exam.entity.ExamPaper;
import com.interviewlab.exam.entity.PaperQuestion;
import com.interviewlab.exam.integration.StartLockManager;
import com.interviewlab.exam.mapper.AttemptAnswerMapper;
import com.interviewlab.exam.mapper.ExamAttemptMapper;
import com.interviewlab.exam.mapper.ExamPaperMapper;
import com.interviewlab.exam.mapper.PaperQuestionMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 考试场次（05 §5.4.5 E2~E9）。
 *
 * <p><b>E4102 开考并发</b>：Redis SETNX 互斥（StartLockManager，02 §9 db3）
 * <b>按用户单键</b>串行化同用户开考（跨卷并发同样互斥），锁在<b>事务完成后</b>
 * （afterCompletion）才释放 + 事务内 DB 权威复查「无进行中场次」——同一用户同时
 * 只允许一场 ONGOING（05 §3.4 E4102「已有进行中的考试」，J4 重复开考 409）。</p>
 *
 * <p><b>E4101 写态防线（锁行重验，rev-qual F3 修复）</b>：saveAnswer/rate/submit/
 * abandon 一律先 {@code SELECT … FOR UPDATE} 锁 attempt 行再重验状态——并发
 * 写在行锁上串行化，锁内读到的必是最新已提交状态：双击交卷恰一 200 一 409
 * E4101；交卷后写答案/评分在重验处 409（J4 交卷后改答案 409 的并发级保证）。</p>
 *
 * <p><b>E5/E6 补评口径（契约内矛盾取合法侧，歧义已登记待 changelog）</b>：
 * 05 E6 注「未评分按 0 计入，<b>报告页可补评</b>」与 05 E5 特有错误码 E4101
 * （交卷后禁改）存在契约内矛盾——实现取两侧交集：SUBMITTED 场次<b>仅未评（-1）</b>
 * 题目允许补评一次并联动重算 score（byCategory 为读时聚合自动联动）；已评再改
 * 或 ABANDONED 场次一律 409 E4101。口径差异需 06 §4 changelog 拍板（删除 E6
 * 「可补评」注记或明确补评=未评题一次性）。</p>
 *
 * <p><b>快照隔离</b>：开考时把 paper_question 复制为 attempt_answer——E11 重抽/
 * bank 下架不影响进行中场次与历史报告（05 E11、04 §4）。</p>
 *
 * <p><b>错题联动口径</b>：02 §8 无环图 exam 不调 learning——E8 报告携带
 * selfRating≤1 的题目清单由<b>前端编排</b>逐题调 svc-learning L9 加错；服务间不直连。</p>
 */
@Service
public class AttemptService {

    private final ExamPaperMapper examPaperMapper;
    private final ExamAttemptMapper examAttemptMapper;
    private final PaperQuestionMapper paperQuestionMapper;
    private final AttemptAnswerMapper attemptAnswerMapper;
    private final StartLockManager startLockManager;

    public AttemptService(ExamPaperMapper examPaperMapper, ExamAttemptMapper examAttemptMapper,
                          PaperQuestionMapper paperQuestionMapper, AttemptAnswerMapper attemptAnswerMapper,
                          StartLockManager startLockManager) {
        this.examPaperMapper = examPaperMapper;
        this.examAttemptMapper = examAttemptMapper;
        this.paperQuestionMapper = paperQuestionMapper;
        this.attemptAnswerMapper = attemptAnswerMapper;
        this.startLockManager = startLockManager;
    }

    /** E2 开考（题面即开即得；E3101 试卷不存在/下架；E4102 已有进行中）。 */
    @Transactional
    public AttemptStartVO start(long userId, long paperId) {
        if (!startLockManager.tryLock(userId)) {
            throw new BizException(ErrorCode.E4102);
        }
        // 锁释放挂事务完成之后（rev-arch F2 竞窗修复）：事务内 finally 提前解锁时，
        // 并发请求可在本事务提交前获锁并通过 DB 复查（READ COMMITTED 读不到未提交行）
        boolean deferredUnlock = false;
        if (org.springframework.transaction.support.TransactionSynchronizationManager
                .isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            startLockManager.unlock(userId);
                        }
                    });
            deferredUnlock = true;
        }
        try {
            ExamPaper paper = examPaperMapper.selectById(paperId);
            if (paper == null || paper.getStatus() == null || paper.getStatus() != 1) {
                throw new BizException(ErrorCode.E3101);
            }
            // DB 权威复查：同一用户任一进行中场次 → E4102
            Long ongoing = ongoingAttemptId(userId);
            if (ongoing != null) {
                throw new BizException(ErrorCode.E4102);
            }
            List<PaperQuestion> paperQuestions = paperQuestionMapper.selectList(
                    new LambdaQueryWrapper<PaperQuestion>()
                            .eq(PaperQuestion::getPaperId, paperId)
                            .orderByAsc(PaperQuestion::getSortOrder));
            if (paperQuestions.isEmpty()) {
                throw new BizException(ErrorCode.E3101);
            }

            ExamAttempt attempt = new ExamAttempt();
            attempt.setPaperId(paperId);
            attempt.setPaperName(paper.getName());
            attempt.setUserId(userId);
            attempt.setStatus(ExamAttempt.STATUS_ONGOING);
            attempt.setQuestionCount(paperQuestions.size());
            attempt.setStartAt(LocalDateTime.now());
            examAttemptMapper.insert(attempt);

            // 快照隔离：题目集复制进 attempt_answer（content 空、self_rating=-1）
            List<AttemptStartVO.StartQuestion> questions = new ArrayList<>(paperQuestions.size());
            for (PaperQuestion pq : paperQuestions) {
                AttemptAnswer answer = new AttemptAnswer();
                answer.setAttemptId(attempt.getId());
                answer.setQuestionId(pq.getQuestionId());
                answer.setSortOrder(pq.getSortOrder());
                answer.setQTitle(pq.getQTitle());
                answer.setQDifficulty(pq.getQDifficulty());
                answer.setCategoryId(pq.getCategoryId());
                answer.setCategoryName(pq.getCategoryName());
                answer.setContent(null);
                answer.setSelfRating(AttemptAnswer.RATING_UNRATED);
                attemptAnswerMapper.insert(answer);
                questions.add(new AttemptStartVO.StartQuestion(pq.getQuestionId(), pq.getSortOrder(),
                        pq.getQTitle(), pq.getQDifficulty()));
            }
            return new AttemptStartVO(attempt.getId(), paper.getDurationMin(), questions);
        } finally {
            if (!deferredUnlock) {
                // 非事务上下文（防御分支，@Transactional 保证正常路径不走此处）：立即释放
                startLockManager.unlock(userId);
            }
        }
    }

    /** E3 详情（非本人/不存在 → 404 E3101，防枚举）。 */
    public AttemptDetailVO detail(long userId, long attemptId) {
        ExamAttempt attempt = requireOwned(userId, attemptId);
        List<AttemptAnswer> answers = answersOf(attemptId);
        List<AttemptDetailVO.AnswerItem> items = answers.stream()
                .map(a -> new AttemptDetailVO.AnswerItem(a.getQuestionId(), a.getQTitle(),
                        a.getQDifficulty(), a.getContent(), a.getSelfRating()))
                .toList();
        Integer durationMin = requirePaperDuration(attempt.getPaperId());
        AttemptDetailVO.AttemptInfo info = new AttemptDetailVO.AttemptInfo(attempt.getId(),
                attempt.getStatus(), attempt.getScore(), durationMin, attempt.getStartAt(), attempt.getSubmitAt());
        return new AttemptDetailVO(info, items);
    }

    /** E4 暂存作答（交卷/弃考后 → 409 E4101；跨场题目 → 404 E3101）。 */
    @Transactional
    public java.time.LocalDateTime saveAnswer(long userId, long attemptId, long questionId, String content) {
        // 锁行重验：与交卷在 attempt 行锁上串行化，锁内状态必为最新已提交值
        ExamAttempt attempt = requireOwnedForUpdate(userId, attemptId);
        requireOngoing(attempt);
        AttemptAnswer answer = requireAnswer(attemptId, questionId);
        answer.setContent(content);
        attemptAnswerMapper.updateById(answer);
        return LocalDateTime.now();
    }

    /**
     * E5 自评（ONGOING 自由作评；SUBMITTED 仅未评（-1）题允许<b>补评一次</b>并联动
     * 重算 score（05 E6「报告页可补评」合法侧，口径见类注）；已评再改/ABANDONED
     * → 409 E4101；并发补评同题在行锁上串行化，恰一成功）。
     */
    @Transactional
    public Integer rate(long userId, long attemptId, long questionId, Integer selfRating) {
        ExamAttempt attempt = requireOwnedForUpdate(userId, attemptId);
        AttemptAnswer answer = requireAnswer(attemptId, questionId);
        if (ExamAttempt.STATUS_SUBMITTED.equals(attempt.getStatus())) {
            // 交卷后：补评（未评 → 评一次，score 联动重算）或拒（已评再改 → E4101）
            boolean unrated = answer.getSelfRating() == null
                    || answer.getSelfRating() == AttemptAnswer.RATING_UNRATED;
            if (!unrated) {
                throw new BizException(ErrorCode.E4101);
            }
            answer.setSelfRating(selfRating);
            attemptAnswerMapper.updateById(answer);
            recalcScore(attemptId);
            return selfRating;
        }
        requireOngoing(attempt);
        answer.setSelfRating(selfRating);
        attemptAnswerMapper.updateById(answer);
        return selfRating;
    }

    /** E6 交卷（未评分按 0 计入；重复交卷/交卷并发 → 409 E4101，行锁重验恰一成功）。 */
    @Transactional
    public SubmitVO submit(long userId, long attemptId) {
        ExamAttempt attempt = requireOwnedForUpdate(userId, attemptId);
        if (!ExamAttempt.STATUS_ONGOING.equals(attempt.getStatus())) {
            throw new BizException(ErrorCode.E4101);
        }
        List<AttemptAnswer> answers = answersOf(attemptId);
        List<Integer> ratings = answers.stream().map(AttemptAnswer::getSelfRating).toList();
        BigDecimal score = ScoreCalculator.score(ratings);
        int ratedCount = (int) answers.stream()
                .filter(a -> a.getSelfRating() != null && a.getSelfRating() >= 0).count();

        LocalDateTime now = LocalDateTime.now();
        attempt.setStatus(ExamAttempt.STATUS_SUBMITTED);
        attempt.setScore(score);
        attempt.setSubmitAt(now);
        attempt.setDurationSec((int) java.time.Duration.between(attempt.getStartAt(), now).getSeconds());
        examAttemptMapper.updateById(attempt);
        return new SubmitVO(attempt.getId(), score, ratedCount, answers.size() - ratedCount);
    }

    /** E7 弃考（重复弃考/已交卷 → 409 E4101）。 */
    @Transactional
    public AbandonVO abandon(long userId, long attemptId) {
        ExamAttempt attempt = requireOwnedForUpdate(userId, attemptId);
        requireOngoing(attempt);
        attempt.setStatus(ExamAttempt.STATUS_ABANDONED);
        examAttemptMapper.updateById(attempt);
        return new AbandonVO(ExamAttempt.STATUS_ABANDONED);
    }

    /** E8 报告（ONGOING 场次返回临时报告；快照统计不受 bank 下架影响）。 */
    public ReportVO report(long userId, long attemptId) {
        ExamAttempt attempt = requireOwned(userId, attemptId);
        List<AttemptAnswer> answers = answersOf(attemptId);
        List<Integer> ratings = answers.stream().map(AttemptAnswer::getSelfRating).toList();
        BigDecimal score = ExamAttempt.STATUS_SUBMITTED.equals(attempt.getStatus())
                ? attempt.getScore()
                : ScoreCalculator.score(ratings);

        // byCategory：分类快照聚合得分率（rate=Σweight/count×100，未评按 0 计入）
        Map<Long, List<Integer>> byCategory = new LinkedHashMap<>();
        for (AttemptAnswer answer : answers) {
            byCategory.computeIfAbsent(answer.getCategoryId() == null ? 0L : answer.getCategoryId(),
                            k -> new ArrayList<>())
                    .add(answer.getSelfRating());
        }
        List<ReportVO.CategoryRate> categoryRates = byCategory.entrySet().stream()
                .map(e -> new ReportVO.CategoryRate(e.getKey(), categoryNameOf(answers, e.getKey()),
                        ScoreCalculator.categoryRate(e.getValue())))
                .toList();

        List<ReportVO.ReportItem> items = answers.stream()
                .map(a -> new ReportVO.ReportItem(a.getQuestionId(), a.getQTitle(), a.getSelfRating()))
                .toList();
        return new ReportVO(score, categoryRates, items);
    }

    /** E9 我的考试列表（status 可选枚举校验 G0101）。 */
    public PageVO<AttemptBriefVO> page(long userId, PageReq pageReq, String status) {
        if (status != null && !status.isBlank()
                && !Set.of(ExamAttempt.STATUS_ONGOING, ExamAttempt.STATUS_SUBMITTED,
                ExamAttempt.STATUS_ABANDONED).contains(status)) {
            throw new BizException(ErrorCode.G0101);
        }
        Page<ExamAttempt> page = examAttemptMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()),
                new LambdaQueryWrapper<ExamAttempt>()
                        .eq(ExamAttempt::getUserId, userId)
                        .eq(status != null && !status.isBlank(), ExamAttempt::getStatus, status)
                        .orderByDesc(ExamAttempt::getStartAt)
                        .orderByDesc(ExamAttempt::getId));
        List<AttemptBriefVO> list = page.getRecords().stream()
                .map(a -> new AttemptBriefVO(a.getId(), a.getPaperName(), a.getStatus(), a.getScore(),
                        a.getQuestionCount(), a.getStartAt(), a.getSubmitAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    // ---- internal 聚合（E13/E14 由 ExamInternalService 复用） ----

    public ExamAttempt requireOwned(long userId, long attemptId) {
        ExamAttempt attempt = examAttemptMapper.selectById(attemptId);
        // 防枚举：不存在与非本人统一 404 E3101（05 §1）
        if (attempt == null || attempt.getUserId() == null || attempt.getUserId() != userId) {
            throw new BizException(ErrorCode.E3101);
        }
        return attempt;
    }

    /** 当前进行中场次 id（无则 null）。 */
    public Long ongoingAttemptId(long userId) {
        return examAttemptMapper.selectList(new LambdaQueryWrapper<ExamAttempt>()
                        .eq(ExamAttempt::getUserId, userId)
                        .eq(ExamAttempt::getStatus, ExamAttempt.STATUS_ONGOING)
                        .orderByDesc(ExamAttempt::getId)
                        .last("LIMIT 1"))
                .stream().findFirst().map(ExamAttempt::getId).orElse(null);
    }

    public long countAll() {
        return examAttemptMapper.selectCount(null);
    }

    public long countOngoing() {
        return examAttemptMapper.selectCount(new LambdaQueryWrapper<ExamAttempt>()
                .eq(ExamAttempt::getStatus, ExamAttempt.STATUS_ONGOING));
    }

    public List<ExamAttempt> listSince(LocalDateTime start) {
        return examAttemptMapper.selectList(new LambdaQueryWrapper<ExamAttempt>()
                .ge(ExamAttempt::getStartAt, start));
    }

    public List<ExamAttempt> listStartedToday() {
        return examAttemptMapper.selectList(new LambdaQueryWrapper<ExamAttempt>()
                .ge(ExamAttempt::getStartAt, LocalDateTime.now().toLocalDate().atStartOfDay()));
    }

    // ---- 私有 ----

    /**
     * 写态入口专用（rev-qual F3）：{@code SELECT … FOR UPDATE} 锁 attempt 行 +
     * 归属校验。行锁使同场次的写操作（暂存/评分/交卷/弃考/补评）在锁上串行化，
     * 锁内读到的状态必为最新已提交值——check-then-act 的竞窗在锁粒度上闭合；
     * 防枚举：不存在与非本人统一 404 E3101（05 §1）。
     */
    private ExamAttempt requireOwnedForUpdate(long userId, long attemptId) {
        ExamAttempt attempt = examAttemptMapper.selectOne(new LambdaQueryWrapper<ExamAttempt>()
                .eq(ExamAttempt::getId, attemptId)
                .last("FOR UPDATE"));
        if (attempt == null || attempt.getUserId() == null || attempt.getUserId() != userId) {
            throw new BizException(ErrorCode.E3101);
        }
        return attempt;
    }

    /** 补评后 score 联动重算（显式只写 score 列；byCategory 为读时聚合自动联动）。 */
    private void recalcScore(long attemptId) {
        List<Integer> ratings = answersOf(attemptId).stream()
                .map(AttemptAnswer::getSelfRating).toList();
        ExamAttempt patch = new ExamAttempt();
        patch.setId(attemptId);
        patch.setScore(ScoreCalculator.score(ratings));
        examAttemptMapper.updateById(patch);
    }

    private static void requireOngoing(ExamAttempt attempt) {
        if (!ExamAttempt.STATUS_ONGOING.equals(attempt.getStatus())) {
            // 契约 E4101：考试已交卷，禁止修改（弃考同态冻结）
            throw new BizException(ErrorCode.E4101);
        }
    }

    private AttemptAnswer requireAnswer(long attemptId, long questionId) {
        AttemptAnswer answer = attemptAnswerMapper.selectOne(new LambdaQueryWrapper<AttemptAnswer>()
                .eq(AttemptAnswer::getAttemptId, attemptId)
                .eq(AttemptAnswer::getQuestionId, questionId));
        if (answer == null) {
            // 题目不属于该场次 → 资源不存在语义（防枚举同 E3101）
            throw new BizException(ErrorCode.E3101);
        }
        return answer;
    }

    private List<AttemptAnswer> answersOf(long attemptId) {
        return attemptAnswerMapper.selectList(new LambdaQueryWrapper<AttemptAnswer>()
                .eq(AttemptAnswer::getAttemptId, attemptId)
                .orderByAsc(AttemptAnswer::getSortOrder));
    }

    private Integer requirePaperDuration(Long paperId) {
        ExamPaper paper = examPaperMapper.selectById(paperId);
        return paper != null ? paper.getDurationMin() : null;
    }

    private static String categoryNameOf(List<AttemptAnswer> answers, long categoryId) {
        return answers.stream()
                .filter(a -> a.getCategoryId() != null && a.getCategoryId() == categoryId)
                .map(AttemptAnswer::getCategoryName)
                .findFirst()
                .orElse("未分类");
    }
}
