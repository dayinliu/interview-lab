package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.api.contract.dto.LearningStatsSummaryDTO;
import com.interviewlab.api.contract.dto.LearningSummaryDTO;
import com.interviewlab.api.contract.dto.LearningTrendDTO;
import com.interviewlab.learning.entity.LearnRecord;
import com.interviewlab.learning.mapper.LearnRecordMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * svc-learning internal 服务（05 §5.4.4 L18/L19/L21，仅 compose 内网可达：
 * gateway 不路由 /internal + InternalAccessFilter 双保险，02 §3.2/§6）。
 *
 * <p>口径（与 05 契约字段一一对应）：</p>
 * <ul>
 *   <li>L19 activeUsers7d：7 天内有学习动作（learn_record 活跃归日 / 复习评分）的去重用户数；</li>
 *   <li>L21 learnOps：每日学习操作数 = learn_record 新建 + 掌握事件（learned_at）
 *       + SRS 评分事件（review_plan.last_reviewed_at）按日合计。</li>
 * </ul>
 */
@Service
public class LearningInternalService {

    /** L21 趋势天数上限（05 契约 days≤90）。 */
    public static final int MAX_TREND_DAYS = 90;

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final LearnRecordMapper learnRecordMapper;
    private final WrongBookService wrongBookService;
    private final FavoriteService favoriteService;
    private final NoteService noteService;
    private final ReviewService reviewService;
    private final DashboardService dashboardService;

    public LearningInternalService(LearnRecordMapper learnRecordMapper, WrongBookService wrongBookService,
                                   FavoriteService favoriteService, NoteService noteService,
                                   ReviewService reviewService, DashboardService dashboardService) {
        this.learnRecordMapper = learnRecordMapper;
        this.wrongBookService = wrongBookService;
        this.favoriteService = favoriteService;
        this.noteService = noteService;
        this.reviewService = reviewService;
        this.dashboardService = dashboardService;
    }

    /** L18 用户学习摘要（svc-ai 面试弱项注入，weakCategories ≤3）。 */
    public LearningSummaryDTO summary(long userId) {
        return dashboardService.summaryForUser(userId);
    }

    /** L19 学习统计汇总（svc-admin O1 数据源）。 */
    public LearningStatsSummaryDTO statsSummary() {
        LocalDateTime sevenDaysAgo = LocalDate.now().minusDays(6).atStartOfDay();
        long activeUsers7d = distinctActiveUsers(sevenDaysAgo);
        long learnedTotal = learnRecordMapper.selectCount(new QueryWrapper<LearnRecord>()
                .eq("status", LearnRecordService.STATUS_LEARNED));
        long todayLearned = learnRecordMapper.selectCount(new QueryWrapper<LearnRecord>()
                .isNotNull("learned_at")
                .ge("learned_at", LocalDate.now().atStartOfDay()));
        long wrongTotal = wrongBookService.countAll();
        long favoriteTotal = favoriteService.countAll();
        return new LearningStatsSummaryDTO(activeUsers7d, learnedTotal, todayLearned, wrongTotal, favoriteTotal);
    }

    /** L21 学习操作趋势（连续日期 0 填充；days 越界 G0101）。 */
    public List<LearningTrendDTO> statsTrend(Integer days) {
        if (days == null || days < 1 || days > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.G0101);
        }
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(days - 1L);
        LocalDateTime startTime = start.atStartOfDay();

        Map<String, Long> ops = new LinkedHashMap<>();
        for (int i = 0; i < days; i++) {
            ops.put(DATE_FORMAT.format(start.plusDays(i)), 0L);
        }

        // 1) learn_record 新建
        QueryWrapper<LearnRecord> createdWrapper = new QueryWrapper<>();
        createdWrapper.select("DATE(created_at) AS stat_date", "COUNT(*) AS cnt")
                .ge("created_at", startTime)
                .groupBy("stat_date");
        mergeDayCounts(ops, learnRecordMapper.selectMaps(createdWrapper));
        // 2) 掌握事件
        QueryWrapper<LearnRecord> learnedWrapper = new QueryWrapper<>();
        learnedWrapper.select("DATE(learned_at) AS stat_date", "COUNT(*) AS cnt")
                .isNotNull("learned_at")
                .ge("learned_at", startTime)
                .groupBy("stat_date");
        mergeDayCounts(ops, learnRecordMapper.selectMaps(learnedWrapper));
        // 3) SRS 评分事件
        for (Map.Entry<String, Long> entry : dayCounts(reviewService.listReviewedSinceGlobal(startTime)).entrySet()) {
            ops.merge(entry.getKey(), entry.getValue(), Long::sum);
        }

        List<LearningTrendDTO> trend = new ArrayList<>(days);
        for (Map.Entry<String, Long> entry : new TreeMap<>(ops).entrySet()) {
            trend.add(new LearningTrendDTO(entry.getKey(), entry.getValue()));
        }
        return trend;
    }

    /** 7 天活跃去重用户（学习侧 ∪ 复习侧）。 */
    private long distinctActiveUsers(LocalDateTime since) {
        LinkedHashMap<Long, Boolean> users = new LinkedHashMap<>();
        QueryWrapper<LearnRecord> learnWrapper = new QueryWrapper<>();
        learnWrapper.select("DISTINCT user_id")
                .ge("IFNULL(last_read_at, IFNULL(learned_at, created_at))", since);
        for (Map<String, Object> row : learnRecordMapper.selectMaps(learnWrapper)) {
            Object uid = row.get("user_id");
            if (uid != null) {
                users.put(((Number) uid).longValue(), Boolean.TRUE);
            }
        }
        for (Long uid : reviewService.distinctActiveUsersSince(since)) {
            users.put(uid, Boolean.TRUE);
        }
        return users.size();
    }

    private static void mergeDayCounts(Map<String, Long> target, List<Map<String, Object>> rows) {
        if (rows == null) {
            return;
        }
        for (Map<String, Object> row : rows) {
            Object statDate = row.get("stat_date");
            Object cnt = row.get("cnt");
            if (statDate != null && cnt != null) {
                target.merge(String.valueOf(statDate), ((Number) cnt).longValue(), Long::sum);
            }
        }
    }

    /** 复习评分事件按日合计（plan.last_reviewed_at 归日）。 */
    private static Map<String, Long> dayCounts(List<com.interviewlab.learning.entity.ReviewPlan> plans) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (com.interviewlab.learning.entity.ReviewPlan plan : plans) {
            if (plan.getLastReviewedAt() != null) {
                counts.merge(DATE_FORMAT.format(plan.getLastReviewedAt()), 1L, Long::sum);
            }
        }
        return counts;
    }
}
