package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.config.LearningProperties;
import com.interviewlab.learning.dto.GradeResultVO;
import com.interviewlab.learning.dto.ReviewTodayVO;
import com.interviewlab.learning.entity.ReviewPlan;
import com.interviewlab.learning.mapper.ReviewPlanMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * SRS 复习（05 §5.4.4 L14/L15；算法纯函数抽离 {@link SrsAlgorithm}）。
 *
 * <p>计划创建入口：L6 显式标记「待复习」时 {@link #ensurePlan}（stage=1、立即到期进今日队列）。
 * L15 评分三分支（06 §2 必测）：</p>
 * <ul>
 *   <li>0 忘 → stage 重置 1、间隔 1 天，同步 learn_record.status=2（D1：不触碰 readCount）；</li>
 *   <li>1 模糊 → stage 不变、重复当前间隔；</li>
 *   <li>2 掌握 → stage+1，7 级毕业 → plan.status=1 + learn_record.status=1/learned_at。</li>
 * </ul>
 *
 * <p>今日队列口径（04 §3.3）：status=0 且 next_review_at ≤ 今夜 24:00，按到期时间升序，
 * 返回 ≤{@code LearningProperties#getReviewTodayLimit()} 条，dueCount 为到期总数。</p>
 */
@Service
public class ReviewService {

    /** 计划进行中。 */
    public static final int PLAN_ONGOING = 0;
    /** 计划毕业。 */
    public static final int PLAN_GRADUATED = 1;

    private final ReviewPlanMapper reviewPlanMapper;
    private final LearnRecordService learnRecordService;
    private final LearningProperties properties;

    public ReviewService(ReviewPlanMapper reviewPlanMapper, LearnRecordService learnRecordService,
                         LearningProperties properties) {
        this.reviewPlanMapper = reviewPlanMapper;
        this.learnRecordService = learnRecordService;
        this.properties = properties;
    }

    /** L14 今日复习队列。
     * 到期边界口径（rev-style A4）：实现取「≤ 今日 23:59:59」，与 04 §3.3「≤今夜
     * 24:00」存在理论 1 秒差（23:59:59~24:00:00 之间）；next_review_at 由
     * {@code now.plusDays(n)} 生成不会落在该秒内，无实害，按现口径固化。 */
    public ReviewTodayVO today(long userId) {
        LocalDateTime endOfToday = LocalDate.now().atTime(23, 59, 59);
        LambdaQueryWrapper<ReviewPlan> due = new LambdaQueryWrapper<ReviewPlan>()
                .eq(ReviewPlan::getUserId, userId)
                .eq(ReviewPlan::getStatus, PLAN_ONGOING)
                .le(ReviewPlan::getNextReviewAt, endOfToday);
        long dueCount = reviewPlanMapper.selectCount(due);
        List<ReviewTodayVO.Item> items = reviewPlanMapper.selectList(
                        due.orderByAsc(ReviewPlan::getNextReviewAt)
                                .orderByAsc(ReviewPlan::getId)
                                .last("LIMIT " + properties.getReviewTodayLimit()))
                .stream()
                .map(p -> new ReviewTodayVO.Item(p.getQuestionId(), p.getQTitle(), p.getQDifficulty(),
                        p.getStage(), p.getLastReviewedAt()))
                .toList();
        return new ReviewTodayVO(dueCount, items);
    }

    /**
     * L15 评分（rating 0/1/2，非法 → L1102；无进行中计划 → 404 L3101）。
     */
    @Transactional
    public GradeResultVO grade(long userId, long questionId, Integer rating) {
        if (rating == null || rating < 0 || rating > 2) {
            throw new BizException(ErrorCode.L1102);
        }
        ReviewPlan plan = findByUserAndQuestion(userId, questionId);
        if (plan == null || plan.getStatus() == null || plan.getStatus() != PLAN_ONGOING) {
            throw new BizException(ErrorCode.L3101);
        }
        LocalDateTime now = LocalDateTime.now();
        SrsAlgorithm.GradeOutcome outcome = SrsAlgorithm.grade(plan.getStage(), rating, now);

        plan.setStage(outcome.stage());
        plan.setLastReviewedAt(now);
        if (outcome.graduated()) {
            // 7 级毕业：plan.status=1；next_review_at 列 NOT NULL——保留原值（队列查询按 status=0 过滤，不再出现）
            plan.setStatus(PLAN_GRADUATED);
            reviewPlanMapper.updateById(plan);
            // 契约：毕业 → learn_record.status=1（D3 同构：本地快照，不依赖 bank）
            learnRecordService.upsertStatusForSnapshot(userId, snapshotOf(plan),
                    LearnRecordService.STATUS_LEARNED, true);
        } else {
            plan.setNextReviewAt(outcome.nextReviewAt());
            reviewPlanMapper.updateById(plan);
            if (rating == 0) {
                // 契约：忘 → 同步 learn_record.status=2
                learnRecordService.upsertStatusForSnapshot(userId, snapshotOf(plan),
                        LearnRecordService.STATUS_REVIEWING, false);
            }
        }
        return new GradeResultVO(outcome.stage(), outcome.nextReviewAt(), outcome.graduated());
    }

    /**
     * SRS 入队（L6 status=2 调用）：无计划则建 stage=1、立即到期；已有计划不降级不复活
     * （毕业计划保持毕业，进行中计划保持原进度）。
     */
    @Transactional
    public void ensurePlan(long userId, QuestionSnapDTO snap) {
        ReviewPlan existing = findByUserAndQuestion(userId, snap.id());
        if (existing != null) {
            return;
        }
        ReviewPlan plan = new ReviewPlan();
        plan.setUserId(userId);
        plan.setQuestionId(snap.id());
        plan.setQTitle(snap.title());
        plan.setQDifficulty(snap.difficulty());
        plan.setPositionCode(snap.positionCode());
        plan.setStage(SrsAlgorithm.MIN_STAGE);
        plan.setNextReviewAt(LocalDateTime.now());
        plan.setStatus(PLAN_ONGOING);
        try {
            reviewPlanMapper.insert(plan);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发入队竞窗兜底（uk_user_question）：计划已由并发请求创建，ensure 语义幂等
        }
    }

    /** 今日到期数（L17 todayReview）。 */
    public long dueCount(long userId) {
        return reviewPlanMapper.selectCount(new LambdaQueryWrapper<ReviewPlan>()
                .eq(ReviewPlan::getUserId, userId)
                .eq(ReviewPlan::getStatus, PLAN_ONGOING)
                .le(ReviewPlan::getNextReviewAt, LocalDate.now().atTime(23, 59, 59)));
    }

    /** 最近复习事件数按日统计（L16 trend reviews 口径）。 */
    public List<ReviewPlan> listReviewedSince(long userId, LocalDateTime start) {
        return reviewPlanMapper.selectList(new LambdaQueryWrapper<ReviewPlan>()
                .eq(ReviewPlan::getUserId, userId)
                .ge(ReviewPlan::getLastReviewedAt, start));
    }

    /** 全站最近复习事件（L19/L21 聚合）。 */
    public List<ReviewPlan> listReviewedSinceGlobal(LocalDateTime start) {
        return reviewPlanMapper.selectList(new LambdaQueryWrapper<ReviewPlan>()
                .ge(ReviewPlan::getLastReviewedAt, start));
    }

    /** 近 N 天活跃用户 id 去重（L19 activeUsers7d 复习侧）。 */
    public List<Long> distinctActiveUsersSince(LocalDateTime start) {
        return reviewPlanMapper.selectList(new LambdaQueryWrapper<ReviewPlan>()
                        .ge(ReviewPlan::getLastReviewedAt, start)
                        .select(ReviewPlan::getUserId))
                .stream().map(ReviewPlan::getUserId).distinct().toList();
    }

    public ReviewPlan findByUserAndQuestion(long userId, long questionId) {
        return reviewPlanMapper.selectOne(new LambdaQueryWrapper<ReviewPlan>()
                .eq(ReviewPlan::getUserId, userId)
                .eq(ReviewPlan::getQuestionId, questionId));
    }

    /** 由计划行构造本地快照（不回查 bank，04 §4 快照只读原则）。 */
    private static QuestionSnapDTO snapshotOf(ReviewPlan plan) {
        return new QuestionSnapDTO(plan.getQuestionId(), plan.getQTitle(), plan.getQDifficulty(),
                plan.getPositionCode(), null, null, 1);
    }
}
