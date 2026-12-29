package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.config.LearningProperties;
import com.interviewlab.learning.dto.DashboardVO;
import com.interviewlab.learning.dto.FavoriteVO;
import com.interviewlab.learning.dto.WorkbenchVO;
import com.interviewlab.learning.entity.LearnRecord;
import com.interviewlab.learning.entity.Note;
import com.interviewlab.learning.entity.ReviewPlan;
import com.interviewlab.learning.entity.WrongBook;
import com.interviewlab.learning.integration.BankQuestionGateway;
import com.interviewlab.learning.mapper.LearnRecordMapper;
import com.interviewlab.learning.mapper.NoteMapper;
import com.interviewlab.learning.mapper.ReviewPlanMapper;
import com.interviewlab.learning.mapper.WrongBookMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 仪表盘与工作台聚合（05 §5.4.4 L16/L17；P1 图表唯一数据源，前端不二次计算）。
 *
 * <p>口径与零除保护（06 §2 必测：工作台聚合零除保护）：</p>
 * <ul>
 *   <li>streakDays：连续活跃天数（活跃日=当日在 learn_record 有读/标记动作的题数&gt;0），
 *       今日未活跃时从昨日回溯（连击不因当天尚未学习而清零）；</li>
 *   <li>heatmap（90d）：每日活跃题数，按 DATE(IFNULL(last_read_at,IFNULL(learned_at,created_at))) 归日；</li>
 *   <li>trend（30d）：learned=learned_at 归日计数；reviews=review_plan.last_reviewed_at 归日计数；</li>
 *   <li>categoryRadar / weakCategories：B31 快照 categoryId 聚合（lenient，bank 降级 → 空数组），
 *       masterRate=Σ(status=1)/该分类记录数×100（1 位小数，分母恒&gt;0 由分组保证）；</li>
 *   <li>routeProgress：本地行聚合 doneRate=done/known×100（1 位小数，known&gt;0 才输出）。</li>
 * </ul>
 */
@Service
public class DashboardService {

    private static final Logger log = LoggerFactory.getLogger(DashboardService.class);

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    public static final int HEATMAP_DAYS = 90;
    public static final int TREND_DAYS = 30;

    private final LearnRecordMapper learnRecordMapper;
    private final ReviewPlanMapper reviewPlanMapper;
    private final WrongBookMapper wrongBookMapper;
    private final NoteMapper noteMapper;
    private final FavoriteService favoriteService;
    private final NoteService noteService;
    private final ReviewService reviewService;
    private final RouteProgressService routeProgressService;
    private final BankQuestionGateway bankQuestionGateway;
    private final LearningProperties properties;

    public DashboardService(LearnRecordMapper learnRecordMapper, ReviewPlanMapper reviewPlanMapper,
                            WrongBookMapper wrongBookMapper, NoteMapper noteMapper,
                            FavoriteService favoriteService, NoteService noteService,
                            ReviewService reviewService, RouteProgressService routeProgressService,
                            BankQuestionGateway bankQuestionGateway, LearningProperties properties) {
        this.learnRecordMapper = learnRecordMapper;
        this.reviewPlanMapper = reviewPlanMapper;
        this.wrongBookMapper = wrongBookMapper;
        this.noteMapper = noteMapper;
        this.favoriteService = favoriteService;
        this.noteService = noteService;
        this.reviewService = reviewService;
        this.routeProgressService = routeProgressService;
        this.bankQuestionGateway = bankQuestionGateway;
        this.properties = properties;
    }

    /** L16 仪表盘。 */
    public DashboardVO dashboard(long userId) {
        long totalLearned = learnRecordMapper.selectCount(new QueryWrapper<LearnRecord>()
                .eq("user_id", userId).eq("status", LearnRecordService.STATUS_LEARNED));
        long reviewingCount = learnRecordMapper.selectCount(new QueryWrapper<LearnRecord>()
                .eq("user_id", userId).eq("status", LearnRecordService.STATUS_REVIEWING));
        long wrongOpen = wrongBookMapper.selectCount(new QueryWrapper<WrongBook>()
                .eq("user_id", userId).eq("resolved", 0));
        long favoriteCount = favoriteService.countByUser(userId);
        long noteCount = noteService.countByUser(userId);

        LocalDate today = LocalDate.now();
        List<DashboardVO.HeatItem> heatmap = buildHeatmap(userId, today);
        List<DashboardVO.TrendItem> trend = buildTrend(userId, today);
        List<DashboardVO.RadarItem> categoryRadar = buildCategoryRadar(userId, properties.getRadarMaxCategories());
        int streakDays = streakDays(activityPerDay(userId, HEATMAP_DAYS), today);

        return new DashboardVO(totalLearned, reviewingCount, wrongOpen, favoriteCount, noteCount,
                streakDays, heatmap, trend, categoryRadar);
    }

    /** L17 工作台（修复 1.0 D6）。 */
    public WorkbenchVO workbench(long userId) {
        LearnRecord latest = latestUnmasteredCached(userId);
        WorkbenchVO.ContinueQuestion continueQuestion = latest == null ? null
                : new WorkbenchVO.ContinueQuestion(latest.getQuestionId(), latest.getQTitle());
        long dueCount = reviewService.dueCount(userId);

        List<DashboardVO.RadarItem> radar = buildCategoryRadar(userId, properties.getRadarMaxCategories());
        // L17 契约字段名为 name（非 L16 的 categoryName），独立映射（见 WorkbenchVO 类注）
        List<WorkbenchVO.WeakCategory> weakCategories = radar.stream()
                .sorted(Comparator.comparingDouble(DashboardVO.RadarItem::masterRate))
                .limit(3)
                .map(r -> new WorkbenchVO.WeakCategory(r.categoryId(), r.categoryName(), r.masterRate()))
                .toList();

        List<FavoriteVO> recentFavorites = favoriteService.recent(userId, properties.getRecentFavoritesLimit());
        List<WorkbenchVO.RouteProgressItem> routeProgress = buildRouteProgress(userId);

        int streakDays = streakDays(activityPerDay(userId, HEATMAP_DAYS), LocalDate.now());
        long totalLearned = learnRecordMapper.selectCount(new QueryWrapper<LearnRecord>()
                .eq("user_id", userId).eq("status", LearnRecordService.STATUS_LEARNED));

        return new WorkbenchVO(continueQuestion, new WorkbenchVO.TodayReview(dueCount),
                weakCategories, recentFavorites, routeProgress, streakDays, totalLearned);
    }

    /** L18 摘要（svc-ai 弱项注入）。 */
    public com.interviewlab.api.contract.dto.LearningSummaryDTO summaryForUser(long userId) {
        long learnedCount = learnRecordMapper.selectCount(new QueryWrapper<LearnRecord>()
                .eq("user_id", userId).eq("status", LearnRecordService.STATUS_LEARNED));
        int streakDays = streakDays(activityPerDay(userId, HEATMAP_DAYS), LocalDate.now());
        List<DashboardVO.RadarItem> weak = buildCategoryRadar(userId, properties.getRadarMaxCategories())
                .stream().sorted(Comparator.comparingDouble(DashboardVO.RadarItem::masterRate)).limit(3).toList();
        List<com.interviewlab.api.contract.dto.WeakCategoryDTO> weakCategories = weak.stream()
                .map(r -> new com.interviewlab.api.contract.dto.WeakCategoryDTO(r.categoryId(), r.categoryName(), r.masterRate()))
                .toList();
        return new com.interviewlab.api.contract.dto.LearningSummaryDTO(learnedCount, streakDays, weakCategories);
    }

    // ---- 内部聚合 ----

    private LearnRecord latestUnmasteredCached(long userId) {
        return learnRecordMapper.selectList(new QueryWrapper<LearnRecord>()
                        .eq("user_id", userId)
                        .in("status", LearnRecordService.STATUS_UNLEARNED, LearnRecordService.STATUS_REVIEWING)
                        .isNotNull("last_read_at")
                        .orderByDesc("last_read_at")
                        .last("LIMIT 1"))
                .stream().findFirst().orElse(null);
    }

    /**
     * 每日活跃题数（heat/streak 公共口径）。
     * 归日键：DATE(IFNULL(last_read_at, IFNULL(learned_at, created_at)))。
     */
    public Map<String, Long> activityPerDay(long userId, int days) {
        LocalDateTime start = LocalDate.now().minusDays(days - 1L).atStartOfDay();
        QueryWrapper<LearnRecord> wrapper = new QueryWrapper<>();
        wrapper.select("DATE(IFNULL(last_read_at, IFNULL(learned_at, created_at))) AS stat_date",
                        "COUNT(DISTINCT question_id) AS cnt")
                .eq("user_id", userId)
                .ge("IFNULL(last_read_at, IFNULL(learned_at, created_at))", start)
                .groupBy("stat_date");
        return toDayCounts(learnRecordMapper.selectMaps(wrapper), days);
    }

    /** 热力图（90d 连续日期序列，0 填充）。 */
    private List<DashboardVO.HeatItem> buildHeatmap(long userId, LocalDate today) {
        Map<String, Long> counts = activityPerDay(userId, HEATMAP_DAYS);
        List<DashboardVO.HeatItem> heatmap = new ArrayList<>(HEATMAP_DAYS);
        for (int i = HEATMAP_DAYS - 1; i >= 0; i--) {
            String date = DATE_FORMAT.format(today.minusDays(i));
            heatmap.add(new DashboardVO.HeatItem(date, counts.getOrDefault(date, 0L)));
        }
        return heatmap;
    }

    /** 趋势（30d：learned/reviews）。 */
    private List<DashboardVO.TrendItem> buildTrend(long userId, LocalDate today) {
        LocalDateTime start = today.minusDays(TREND_DAYS - 1L).atStartOfDay();

        QueryWrapper<LearnRecord> learnedWrapper = new QueryWrapper<>();
        learnedWrapper.select("DATE(learned_at) AS stat_date", "COUNT(*) AS cnt")
                .eq("user_id", userId)
                .isNotNull("learned_at")
                .ge("learned_at", start)
                .groupBy("stat_date");
        Map<String, Long> learned = toDayCounts(learnRecordMapper.selectMaps(learnedWrapper), TREND_DAYS);

        QueryWrapper<ReviewPlan> reviewWrapper = new QueryWrapper<>();
        reviewWrapper.select("DATE(last_reviewed_at) AS stat_date", "COUNT(*) AS cnt")
                .eq("user_id", userId)
                .isNotNull("last_reviewed_at")
                .ge("last_reviewed_at", start)
                .groupBy("stat_date");
        Map<String, Long> reviews = toDayCounts(reviewPlanMapper.selectMaps(reviewWrapper), TREND_DAYS);

        List<DashboardVO.TrendItem> trend = new ArrayList<>(TREND_DAYS);
        for (int i = TREND_DAYS - 1; i >= 0; i--) {
            String date = DATE_FORMAT.format(today.minusDays(i));
            trend.add(new DashboardVO.TrendItem(date,
                    learned.getOrDefault(date, 0L), reviews.getOrDefault(date, 0L)));
        }
        return trend;
    }

    /**
     * 分类掌握度雷达（lenient B31 富化；bank 降级 → 空数组）。
     * masterRate = status1 / 分类记录数 × 100，1 位小数（分母恒&gt;0）。
     */
    public List<DashboardVO.RadarItem> buildCategoryRadar(long userId, int maxCategories) {
        List<LearnRecord> records = learnRecordMapper.selectList(new QueryWrapper<LearnRecord>()
                .eq("user_id", userId)
                .select("question_id", "status"));
        if (records.isEmpty()) {
            return List.of();
        }
        List<Long> ids = records.stream().map(LearnRecord::getQuestionId).toList();
        Map<Long, QuestionSnapDTO> snaps = bankQuestionGateway.fetchSnapshotsLenient(ids);
        if (snaps.isEmpty()) {
            return List.of();
        }
        // categoryId → [total, learned]
        Map<Long, long[]> byCategory = new LinkedHashMap<>();
        for (LearnRecord record : records) {
            QuestionSnapDTO snap = snaps.get(record.getQuestionId());
            if (snap == null || snap.categoryId() == null) {
                continue;
            }
            long[] agg = byCategory.computeIfAbsent(snap.categoryId(), k -> new long[2]);
            agg[1]++;
            if (record.getStatus() != null && record.getStatus() == LearnRecordService.STATUS_LEARNED) {
                agg[0]++;
            }
        }
        List<DashboardVO.RadarItem> radar = new ArrayList<>(byCategory.size());
        byCategory.forEach((categoryId, agg) -> {
            // 零除保护：agg[1] 恒 >0（分组键存在才进入）
            double rate = round1(agg[0] * 100.0 / agg[1]);
            radar.add(new DashboardVO.RadarItem(categoryId, categoryNameOf(snaps, categoryId), rate));
        });
        return radar.size() > maxCategories ? radar.subList(0, maxCategories) : radar;
    }

    /** 路线进度 ×3（真实结构名称与分母比例；结构缺失降级本地已知行，零除保护）。 */
    private List<WorkbenchVO.RouteProgressItem> buildRouteProgress(long userId) {
        List<RouteProgressService.WorkbenchRouteProgress> resolved =
                routeProgressService.resolveWorkbenchProgress(userId, properties.getRouteProgressLimit());
        List<WorkbenchVO.RouteProgressItem> items = new ArrayList<>();
        for (RouteProgressService.WorkbenchRouteProgress item : resolved) {
            items.add(new WorkbenchVO.RouteProgressItem(item.routeId(), item.name(), item.doneRate()));
        }
        return items;
    }

    /** 连续活跃天数（今日缺席从昨日回溯；map 空 → 0）。 */
    public static int streakDays(Map<String, Long> activityPerDay, LocalDate today) {
        Map<String, Long> sorted = new TreeMap<>(activityPerDay);
        java.util.Set<String> active = new java.util.HashSet<>();
        for (Map.Entry<String, Long> entry : sorted.entrySet()) {
            if (entry.getValue() != null && entry.getValue() > 0) {
                active.add(entry.getKey());
            }
        }
        LocalDate cursor = today;
        if (!active.contains(DATE_FORMAT.format(cursor))) {
            cursor = today.minusDays(1);
        }
        int streak = 0;
        while (active.contains(DATE_FORMAT.format(cursor))) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    /** selectMaps 行 → date→count（含 days 内 0 填充的连续序列键）。 */
    private static Map<String, Long> toDayCounts(List<Map<String, Object>> rows, int days) {
        Map<String, Long> counts = new LinkedHashMap<>();
        LocalDate start = LocalDate.now().minusDays(days - 1L);
        for (int i = 0; i < days; i++) {
            counts.put(DATE_FORMAT.format(start.plusDays(i)), 0L);
        }
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                Object statDate = row.get("stat_date");
                Object cnt = row.get("cnt");
                if (statDate != null && cnt != null) {
                    counts.merge(String.valueOf(statDate), ((Number) cnt).longValue(), Long::sum);
                }
            }
        }
        return counts;
    }

    private static String categoryNameOf(Map<Long, QuestionSnapDTO> snaps, long categoryId) {
        return snaps.values().stream()
                .filter(s -> s.categoryId() != null && s.categoryId() == categoryId)
                .map(QuestionSnapDTO::categoryName)
                .findFirst()
                .orElse("分类 #" + categoryId);
    }

    /** 1 位小数取整（四舍五入）。 */
    static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
