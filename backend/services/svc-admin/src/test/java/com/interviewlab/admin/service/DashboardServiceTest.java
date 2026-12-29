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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 驾驶舱聚合 L1：O1 六卡并发聚合精确值、单域降级（G5301 fallback envelope → 0）、
 * O2 五路趋势按日合并与缺失日补 0、days 边界 G0101、O3 bank 计数器、
 * Feign 异常（非 envelope）超时降级。
 */
class DashboardServiceTest {

    private UserInternalClient userClient;
    private BankInternalClient bankClient;
    private LearningInternalClient learningClient;
    private ExamInternalClient examClient;
    private AiInternalClient aiClient;
    private DashboardService dashboardService;

    @BeforeEach
    void setUp() {
        userClient = mock(UserInternalClient.class);
        bankClient = mock(BankInternalClient.class);
        learningClient = mock(LearningInternalClient.class);
        examClient = mock(ExamInternalClient.class);
        aiClient = mock(AiInternalClient.class);
        AdminServiceProperties properties = new AdminServiceProperties();
        dashboardService = new DashboardService(userClient, bankClient, learningClient,
                examClient, aiClient, properties);
    }

    private void stubAllHealthy() {
        when(userClient.statsSummary()).thenReturn(Result.ok(new UserStatsSummaryDTO(100, 5, 2)));
        when(bankClient.statsSummary()).thenReturn(Result.ok(new BankStatsSummaryDTO(500,
                Map.of("java", 300L, "frontend", 200L), 12, 3, 8, 20)));
        when(learningClient.statsSummary())
                .thenReturn(Result.ok(new LearningStatsSummaryDTO(30, 800, 50, 90, 120)));
        when(examClient.statsSummary()).thenReturn(Result.ok(new ExamStatsSummaryDTO(40, 6, 2)));
        when(aiClient.statsSummary()).thenReturn(Result.ok(new AiStatsSummaryDTO(15, 3000, 4)));
    }

    @Test
    void overview_should_aggregate_six_cards_from_five_services() {
        stubAllHealthy();

        DashboardService.DashboardOverviewVO vo = dashboardService.overview();

        assertThat(vo.users().total()).isEqualTo(100);
        assertThat(vo.users().newToday()).isEqualTo(5);
        assertThat(vo.bank().total()).isEqualTo(500);
        assertThat(vo.bank().byPosition()).containsEntry("java", 300L);
        assertThat(vo.bank().pendingQc()).isEqualTo(12);
        assertThat(vo.learning().activeUsers7d()).isEqualTo(30);
        assertThat(vo.learning().learnedTotal()).isEqualTo(800);
        assertThat(vo.exam().attemptTotal()).isEqualTo(40);
        assertThat(vo.exam().todayAttempts()).isEqualTo(6);
        assertThat(vo.ai().todayCalls()).isEqualTo(15);
        assertThat(vo.qc().blocking()).isEqualTo(3);
    }

    @Test
    void overview_should_zero_one_domain_when_service_degraded() {
        stubAllHealthy();
        // exam 降级（fallback G5301 envelope）
        when(examClient.statsSummary()).thenReturn(Result.fail(ErrorCode.G5301));

        DashboardService.DashboardOverviewVO vo = dashboardService.overview();

        assertThat(vo.exam().attemptTotal()).isZero();
        assertThat(vo.exam().todayAttempts()).isZero();
        assertThat(vo.users().total()).isEqualTo(100);
        assertThat(vo.ai().todayCalls()).isEqualTo(15);
    }

    @Test
    void overview_should_zero_domain_when_client_throws() {
        stubAllHealthy();
        when(aiClient.statsSummary()).thenThrow(new RuntimeException("connect refused"));

        DashboardService.DashboardOverviewVO vo = dashboardService.overview();
        assertThat(vo.ai().todayCalls()).isZero();
        assertThat(vo.users().total()).isEqualTo(100);
    }

    @Test
    void trend_should_validate_days_bounds_with_g0101() {
        assertThatThrownBy(() -> dashboardService.trend(0))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> dashboardService.trend(91))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
    }

    @Test
    void trend_should_merge_five_sources_and_zero_fill_missing_dates() {
        java.time.format.DateTimeFormatter fmt =
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd");
        String today = LocalDate.now(ZoneId.of("Asia/Shanghai")).format(fmt);
        String yesterday = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1).format(fmt);

        when(userClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of(
                new UserTrendDTO(today, 3), new UserTrendDTO(yesterday, 1))));
        when(bankClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of(
                new BankTrendDTO(today, 10))));
        when(learningClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of(
                new LearningTrendDTO(yesterday, 25))));
        when(aiClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of(
                new AiTrendDTO(today, 7))));
        when(examClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of(
                new ExamTrendDTO(today, 2), new ExamTrendDTO(yesterday, 1))));

        List<DashboardService.TrendPointVO> points = dashboardService.trend(2);

        assertThat(points).hasSize(2);
        DashboardService.TrendPointVO todayPoint = points.get(1);
        assertThat(todayPoint.date()).isEqualTo(today);
        assertThat(todayPoint.newUsers()).isEqualTo(3);
        assertThat(todayPoint.newQuestions()).isEqualTo(10);
        assertThat(todayPoint.learnOps()).isZero();       // 今日 learning 无数据 → 补 0
        assertThat(todayPoint.aiCalls()).isEqualTo(7);
        assertThat(todayPoint.examAttempts()).isEqualTo(2);
        DashboardService.TrendPointVO yesterdayPoint = points.get(0);
        assertThat(yesterdayPoint.newQuestions()).isZero(); // 昨日 bank 无数据 → 补 0
        assertThat(yesterdayPoint.learnOps()).isEqualTo(25);
        assertThat(yesterdayPoint.examAttempts()).isEqualTo(1);
    }

    @Test
    void trend_should_degrade_single_source_to_zeros() {
        when(userClient.statsTrend(anyInt())).thenReturn(Result.fail(ErrorCode.G5301));
        when(bankClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of()));
        when(learningClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of()));
        when(aiClient.statsTrend(anyInt())).thenThrow(new RuntimeException("timeout"));
        when(examClient.statsTrend(anyInt())).thenReturn(Result.ok(List.of()));

        List<DashboardService.TrendPointVO> points = dashboardService.trend(1);
        assertThat(points).hasSize(1);
        assertThat(points.get(0).newUsers()).isZero();
        assertThat(points.get(0).aiCalls()).isZero();
    }

    @Test
    void trend_should_pass_days_to_clients() {
        stubAllHealthy();
        when(userClient.statsTrend(eq(7))).thenReturn(Result.ok(List.of()));
        when(bankClient.statsTrend(eq(7))).thenReturn(Result.ok(List.of()));
        when(learningClient.statsTrend(eq(7))).thenReturn(Result.ok(List.of()));
        when(aiClient.statsTrend(eq(7))).thenReturn(Result.ok(List.of()));
        when(examClient.statsTrend(eq(7))).thenReturn(Result.ok(List.of()));

        List<DashboardService.TrendPointVO> points = dashboardService.trend(7);
        assertThat(points).hasSize(7);
        org.mockito.Mockito.verify(userClient).statsTrend(7);
        org.mockito.Mockito.verify(bankClient).statsTrend(7);
    }

    @Test
    void bank_todo_counters_should_expose_blocking_and_draft() {
        stubAllHealthy();
        long[] counters = dashboardService.bankTodoCounters();
        assertThat(counters[0]).isEqualTo(3);  // blockingQc
        assertThat(counters[1]).isEqualTo(8);  // draftCount

        when(bankClient.statsSummary()).thenReturn(Result.fail(ErrorCode.G5301));
        long[] degraded = dashboardService.bankTodoCounters();
        assertThat(degraded[0]).isZero();
        assertThat(degraded[1]).isZero();
    }
}
