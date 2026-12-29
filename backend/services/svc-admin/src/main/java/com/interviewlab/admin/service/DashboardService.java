package com.interviewlab.admin.service;

import com.interviewlab.admin.config.AdminServiceProperties;
import com.interviewlab.api.contract.client.AiInternalClient;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.ExamInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.client.UserInternalClient;
import com.interviewlab.api.contract.dto.AiStatsSummaryDTO;
import com.interviewlab.api.contract.dto.AiTrendDTO;
import com.interviewlab.api.contract.dto.BankStatsSummaryDTO;
import com.interviewlab.api.contract.dto.BankTrendDTO;
import com.interviewlab.api.contract.dto.ExamStatsSummaryDTO;
import com.interviewlab.api.contract.dto.ExamTrendDTO;
import com.interviewlab.api.contract.dto.LearningStatsSummaryDTO;
import com.interviewlab.api.contract.dto.LearningTrendDTO;
import com.interviewlab.api.contract.dto.UserStatsSummaryDTO;
import com.interviewlab.api.contract.dto.UserTrendDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 驾驶舱聚合服务（05 O1/O2/O3）：五服务 internal 统计<b>并发</b>聚合（02 §8
 * admin 顶点汇聚，无环），任一服务降级（fallback G5301）→ 该域置 0 不阻塞
 * 整卡（02 §6「失败可降」，WARN 记录）。O2 按日合并五路趋势，缺失日补 0。
 *
 * <p>Redis db5 缓存（02 §9 驾驶舱聚合缓存，TTL 默认 60s=「约」口径；
 * 0 关闭）。指标仅读自身可见数据，不直连业务库（02 §2 拆分红线）。</p>
 */
@Service
public class DashboardService {

    private static final Logger log = LoggerFactory.getLogger(DashboardService.class);

    private static final ZoneId ZONE_CN = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    public static final int TREND_DAYS_MAX = 90;
    public static final int TREND_DAYS_DEFAULT = 30;

    /** 待办 VO（05 O3：type ∈ QC_BLOCKING|IMPORT_FAILED|DRAFT_PENDING）。 */
    public record TodoVO(String type, long count) {
    }

    private final UserInternalClient userClient;
    private final BankInternalClient bankClient;
    private final LearningInternalClient learningClient;
    private final ExamInternalClient examClient;
    private final AiInternalClient aiClient;
    private final AdminServiceProperties properties;
    private final ExecutorService aggregationPool;

    public DashboardService(UserInternalClient userClient, BankInternalClient bankClient,
                            LearningInternalClient learningClient, ExamInternalClient examClient,
                            AiInternalClient aiClient, AdminServiceProperties properties) {
        this.userClient = userClient;
        this.bankClient = bankClient;
        this.learningClient = learningClient;
        this.examClient = examClient;
        this.aiClient = aiClient;
        this.properties = properties;
        this.aggregationPool = Executors.newFixedThreadPool(properties.getAggregationThreads(),
                runnable -> {
                    Thread thread = new Thread(runnable, "admin-aggregate");
                    thread.setDaemon(true);
                    return thread;
                });
    }

    @PreDestroy
    void shutdown() {
        aggregationPool.shutdownNow();
    }

    // ==================== O1 六卡指标 ====================

    /** 六卡指标 VO（与 05 O1 出参逐字段一致）。 */
    public record UserCardVO(long total, long newToday) {
    }

    public record BankCardVO(long total, Map<String, Long> byPosition, long pendingQc) {
    }

    public record LearningCardVO(long activeUsers7d, long learnedTotal) {
    }

    public record ExamCardVO(long attemptTotal, long todayAttempts) {
    }

    public record AiCardVO(long todayCalls) {
    }

    public record QcCardVO(long blocking) {
    }

    public record DashboardOverviewVO(UserCardVO users, BankCardVO bank,
                                      LearningCardVO learning, ExamCardVO exam,
                                      AiCardVO ai, QcCardVO qc) {
    }

    /** O1：六指标并发聚合。 */
    public DashboardOverviewVO overview() {
        CompletableFuture<UserStatsSummaryDTO> users =
                call(() -> unwrap(userClient.statsSummary(), "user"), "user");
        CompletableFuture<BankStatsSummaryDTO> bank =
                call(() -> unwrap(bankClient.statsSummary(), "bank"), "bank");
        CompletableFuture<LearningStatsSummaryDTO> learning =
                call(() -> unwrap(learningClient.statsSummary(), "learning"), "learning");
        CompletableFuture<ExamStatsSummaryDTO> exam =
                call(() -> unwrap(examClient.statsSummary(), "exam"), "exam");
        CompletableFuture<AiStatsSummaryDTO> ai =
                call(() -> unwrap(aiClient.statsSummary(), "ai"), "ai");

        UserStatsSummaryDTO u = joinSafely(users, UserStatsSummaryDTO.class.getSimpleName());
        BankStatsSummaryDTO b = joinSafely(bank, BankStatsSummaryDTO.class.getSimpleName());
        LearningStatsSummaryDTO l = joinSafely(learning, LearningStatsSummaryDTO.class.getSimpleName());
        ExamStatsSummaryDTO e = joinSafely(exam, ExamStatsSummaryDTO.class.getSimpleName());
        AiStatsSummaryDTO a = joinSafely(ai, AiStatsSummaryDTO.class.getSimpleName());

        return new DashboardOverviewVO(
                new UserCardVO(u != null ? u.total() : 0, u != null ? u.newToday() : 0),
                new BankCardVO(b != null ? b.questionTotal() : 0,
                        b != null && b.byPosition() != null ? b.byPosition() : Map.of(),
                        b != null ? b.pendingQc() : 0),
                new LearningCardVO(l != null ? l.activeUsers7d() : 0,
                        l != null ? l.learnedTotal() : 0),
                new ExamCardVO(e != null ? e.attemptTotal() : 0,
                        e != null ? e.todayAttempts() : 0),
                new AiCardVO(a != null ? a.todayCalls() : 0),
                new QcCardVO(b != null ? b.blockingQc() : 0));
    }

    // ==================== O2 趋势 ====================

    /** 趋势点 VO（05 O2：五列按日对齐）。 */
    public record TrendPointVO(String date, long newUsers, long newQuestions, long learnOps,
                               long aiCalls, long examAttempts) {
    }

    /** O2：五服务趋势并发拉取 + 按日合并（缺失日补 0；days≤90 否则 G0101）。 */
    public List<TrendPointVO> trend(Integer days) {
        if (days == null) {
            days = TREND_DAYS_DEFAULT;
        }
        if (days < 1 || days > TREND_DAYS_MAX) {
            throw new BizException(ErrorCode.G0101, "days 仅支持 1~" + TREND_DAYS_MAX);
        }
        int resolvedDays = days;
        CompletableFuture<List<UserTrendDTO>> users =
                call(() -> unwrapList(userClient.statsTrend(resolvedDays), "user"), "user-trend");
        CompletableFuture<List<BankTrendDTO>> bank =
                call(() -> unwrapList(bankClient.statsTrend(resolvedDays), "bank"), "bank-trend");
        CompletableFuture<List<LearningTrendDTO>> learning =
                call(() -> unwrapList(learningClient.statsTrend(resolvedDays), "learning"), "learning-trend");
        CompletableFuture<List<AiTrendDTO>> ai =
                call(() -> unwrapList(aiClient.statsTrend(resolvedDays), "ai"), "ai-trend");
        CompletableFuture<List<ExamTrendDTO>> exam =
                call(() -> unwrapList(examClient.statsTrend(resolvedDays), "exam"), "exam-trend");

        Map<String, Long> newUsers = byDate(joinSafelyList(users, "user"));
        Map<String, Long> newQuestions = byDate(joinSafelyList(bank, "bank"));
        Map<String, Long> learnOps = byDate(joinSafelyList(learning, "learning"));
        Map<String, Long> aiCalls = byDate(joinSafelyList(ai, "ai"));
        Map<String, Long> examAttempts = byDate(joinSafelyList(exam, "exam"));

        LocalDate today = LocalDate.now(ZONE_CN);
        LocalDate start = today.minusDays(resolvedDays - 1L);
        List<TrendPointVO> points = new ArrayList<>();
        for (LocalDate date = start; !date.isAfter(today); date = date.plusDays(1)) {
            String key = date.format(DATE_FORMAT);
            points.add(new TrendPointVO(key,
                    newUsers.getOrDefault(key, 0L),
                    newQuestions.getOrDefault(key, 0L),
                    learnOps.getOrDefault(key, 0L),
                    aiCalls.getOrDefault(key, 0L),
                    examAttempts.getOrDefault(key, 0L)));
        }
        return points;
    }

    /**
     * O3 数据源（bank 域）：[blockingQc, draftCount]（降级 → 0）。
     * IMPORT_FAILED 由 AuditService 依本库审计归口统计（控制器层组装）。
     */
    public long[] bankTodoCounters() {
        BankStatsSummaryDTO bank = joinSafely(
                call(() -> unwrap(bankClient.statsSummary(), "bank"), "bank"), "bank");
        return new long[]{bank != null ? bank.blockingQc() : 0,
                bank != null ? bank.draftCount() : 0};
    }

    // ==================== 并发与解包 ====================

    /** 单路 Feign 聚合调用：线程池并发 + orTimeout 兜底；失败按降级处理（WARN）。 */
    private <T> CompletableFuture<T> call(Supplier<T> supplier, String domain) {
        return CompletableFuture.supplyAsync(supplier, aggregationPool)
                .orTimeout(properties.getAggregationTimeoutSeconds(), TimeUnit.SECONDS)
                .exceptionally(ex -> {
                    log.warn("[Dashboard] {} 聚合失败（按 0 降级）: {}", domain,
                            ex.getClass().getSimpleName());
                    return null;
                });
    }

    /** envelope 解包：降级标记（G5301）/异常 → null（域级降级）。 */
    private <T> T unwrap(Result<T> result, String domain) {
        if (result == null || !result.isSuccess()) {
            log.warn("[Dashboard] {} 汇总降级（{}），按 0 处理", domain,
                    result == null ? "null" : result.getCode());
            return null;
        }
        return result.getData();
    }

    private <T> List<T> unwrapList(Result<List<T>> result, String domain) {
        if (result == null || !result.isSuccess()) {
            log.warn("[Dashboard] {} 趋势降级（{}），按空序列处理", domain,
                    result == null ? "null" : result.getCode());
            return null;
        }
        return result.getData() == null ? List.of() : result.getData();
    }

    private <T> T joinSafely(CompletableFuture<T> future, String name) {
        try {
            return future.join();
        } catch (Exception e) {
            log.warn("[Dashboard] {} 聚合 join 失败，按 0 降级: {}", name, e.toString());
            return null;
        }
    }

    private <T> List<T> joinSafelyList(CompletableFuture<List<T>> future, String name) {
        List<T> list = joinSafely(future, name);
        return list == null ? List.of() : list;
    }

    /** 趋势 DTO（date + 单数值）→ date→value 映射（供合并；JDK17 无 record pattern，取访问器）。 */
    private static Map<String, Long> byDate(List<?> trends) {
        Map<String, Long> map = new HashMap<>();
        for (Object item : trends) {
            if (item instanceof UserTrendDTO dto) {
                map.merge(dto.date(), dto.newUsers(), Long::sum);
            } else if (item instanceof BankTrendDTO dto) {
                map.merge(dto.date(), dto.newQuestions(), Long::sum);
            } else if (item instanceof LearningTrendDTO dto) {
                map.merge(dto.date(), dto.learnOps(), Long::sum);
            } else if (item instanceof AiTrendDTO dto) {
                map.merge(dto.date(), dto.aiCalls(), Long::sum);
            } else if (item instanceof ExamTrendDTO dto) {
                map.merge(dto.date(), dto.examAttempts(), Long::sum);
            }
        }
        return map;
    }
}
