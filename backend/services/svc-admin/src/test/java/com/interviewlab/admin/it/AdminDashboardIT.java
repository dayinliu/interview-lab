package com.interviewlab.admin.it;

import com.interviewlab.admin.AdminServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

import static com.interviewlab.admin.it.AdminITSupport.admin;
import static com.interviewlab.admin.it.AdminITSupport.anon;
import static com.interviewlab.admin.it.AdminITSupport.get;
import static com.interviewlab.admin.it.AdminITSupport.send;
import static com.interviewlab.admin.it.AdminITSupport.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

/**
 * T-ADM1 驾驶舱（J7 服务端等价：O1 六卡 / O2 趋势 / O3 待办 + 06 M6 门禁
 * 「驾驶舱数字与库实数对账」——Feign 桩注入已知库实数，聚合值逐字段精确断言）。
 * 访问控制：匿名/USER 直访 → O2101（网关 RoleCheck 之外的服务端二次校验）；
 * days 边界 → G0101。
 */
@SpringBootTest(classes = AdminServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-ops-tables.sql", "/sql/seed-ops.sql"})
class AdminDashboardIT extends AdminITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    private RestTemplate rest;

    /** 五服务统计桩（06 §3：跨服务交互必须桩化）——注入与 seed/桩库一致的已知实数。 */
    @MockBean
    private com.interviewlab.api.contract.client.UserInternalClient userClient;
    @MockBean
    private com.interviewlab.api.contract.client.BankInternalClient bankClient;
    @MockBean
    private com.interviewlab.api.contract.client.LearningInternalClient learningClient;
    @MockBean
    private com.interviewlab.api.contract.client.ExamInternalClient examClient;
    @MockBean
    private com.interviewlab.api.contract.client.AiInternalClient aiClient;

    @BeforeEach
    void setUp() {
        rest = buildClient();
        stubHealthy();
    }

    private void stubHealthy() {
        when(userClient.statsSummary()).thenReturn(com.interviewlab.common.web.Result.ok(
                new com.interviewlab.api.contract.dto.UserStatsSummaryDTO(42, 3, 1)));
        when(bankClient.statsSummary()).thenReturn(com.interviewlab.common.web.Result.ok(
                new com.interviewlab.api.contract.dto.BankStatsSummaryDTO(150,
                        Map.of("java", 100L, "frontend", 50L), 4, 2, 6, 9)));
        when(learningClient.statsSummary()).thenReturn(com.interviewlab.common.web.Result.ok(
                new com.interviewlab.api.contract.dto.LearningStatsSummaryDTO(11, 220, 15, 30, 45)));
        when(examClient.statsSummary()).thenReturn(com.interviewlab.common.web.Result.ok(
                new com.interviewlab.api.contract.dto.ExamStatsSummaryDTO(18, 4, 1)));
        when(aiClient.statsSummary()).thenReturn(com.interviewlab.common.web.Result.ok(
                new com.interviewlab.api.contract.dto.AiStatsSummaryDTO(23, 4600, 3)));
        when(userClient.statsTrend(anyInt())).thenReturn(com.interviewlab.common.web.Result.ok(List.of()));
        when(bankClient.statsTrend(anyInt())).thenReturn(com.interviewlab.common.web.Result.ok(List.of()));
        when(learningClient.statsTrend(anyInt())).thenReturn(com.interviewlab.common.web.Result.ok(List.of()));
        when(examClient.statsTrend(anyInt())).thenReturn(com.interviewlab.common.web.Result.ok(List.of()));
        when(aiClient.statsTrend(anyInt())).thenReturn(com.interviewlab.common.web.Result.ok(List.of()));
    }

    @Test
    void overview_should_aggregate_six_cards_exactly() {
        Resp resp = get(rest, port, "/dashboard/overview", admin());
        assertThat(resp.status()).isEqualTo(200);
        var data = resp.data();
        assertThat(data.get("users").get("total").asLong()).isEqualTo(42);
        assertThat(data.get("users").get("newToday").asLong()).isEqualTo(3);
        assertThat(data.get("bank").get("total").asLong()).isEqualTo(150);
        assertThat(data.get("bank").get("byPosition").get("java").asLong()).isEqualTo(100);
        assertThat(data.get("bank").get("pendingQc").asLong()).isEqualTo(4);
        assertThat(data.get("learning").get("activeUsers7d").asLong()).isEqualTo(11);
        assertThat(data.get("learning").get("learnedTotal").asLong()).isEqualTo(220);
        assertThat(data.get("exam").get("attemptTotal").asLong()).isEqualTo(18);
        assertThat(data.get("exam").get("todayAttempts").asLong()).isEqualTo(4);
        assertThat(data.get("ai").get("todayCalls").asLong()).isEqualTo(23);
        assertThat(data.get("qc").get("blocking").asLong()).isEqualTo(2);
    }

    @Test
    void overview_should_zero_degraded_domain_without_blocking_others() {
        when(examClient.statsSummary()).thenReturn(com.interviewlab.common.web.Result.fail(
                com.interviewlab.common.web.ErrorCode.G5301));

        Resp resp = get(rest, port, "/dashboard/overview", admin());
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data().get("exam").get("attemptTotal").asLong()).isZero();
        assertThat(resp.data().get("users").get("total").asLong()).isEqualTo(42);
        assertThat(resp.data().get("ai").get("todayCalls").asLong()).isEqualTo(23);
    }

    @Test
    void trend_should_merge_five_sources_with_zero_fill_and_validate_days() {
        java.time.format.DateTimeFormatter fmt =
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd");
        String today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).format(fmt);
        when(userClient.statsTrend(anyInt())).thenReturn(com.interviewlab.common.web.Result.ok(List.of(
                new com.interviewlab.api.contract.dto.UserTrendDTO(today, 3))));
        when(aiClient.statsTrend(anyInt())).thenReturn(com.interviewlab.common.web.Result.ok(List.of(
                new com.interviewlab.api.contract.dto.AiTrendDTO(today, 7))));

        Resp resp = get(rest, port, "/dashboard/trend?days=1", admin());
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data()).hasSize(1);
        assertThat(resp.data().get(0).get("date").asText()).isEqualTo(today);
        assertThat(resp.data().get(0).get("newUsers").asLong()).isEqualTo(3);
        assertThat(resp.data().get(0).get("newQuestions").asLong()).isZero();
        assertThat(resp.data().get(0).get("learnOps").asLong()).isZero();
        assertThat(resp.data().get(0).get("aiCalls").asLong()).isEqualTo(7);
        assertThat(resp.data().get(0).get("examAttempts").asLong()).isZero();

        Resp over = get(rest, port, "/dashboard/trend?days=91", admin());
        assertThat(over.status()).isEqualTo(400);
        assertThat(over.codeText()).isEqualTo("G0101");

        Resp edge = get(rest, port, "/dashboard/trend?days=90", admin());
        assertThat(edge.status()).isEqualTo(200);
        assertThat(edge.data()).hasSize(90);
    }

    @Test
    void todos_should_reconcile_with_seed_audit_rows_and_bank_stub() {
        // seed：IMPORT_RUN ×3（真实失败 1 / 无错 1 / 演练失败 1）→ IMPORT_FAILED=1；
        // bank 桩：blockingQc=2 / draftCount=6
        Resp resp = get(rest, port, "/dashboard/todos", admin());
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data()).hasSize(3);
        assertThat(resp.data().get(0).get("type").asText()).isEqualTo("QC_BLOCKING");
        assertThat(resp.data().get(0).get("count").asLong()).isEqualTo(2);
        assertThat(resp.data().get(1).get("type").asText()).isEqualTo("IMPORT_FAILED");
        assertThat(resp.data().get(1).get("count").asLong()).isEqualTo(1);
        assertThat(resp.data().get(2).get("type").asText()).isEqualTo("DRAFT_PENDING");
        assertThat(resp.data().get(2).get("count").asLong()).isEqualTo(6);
    }

    @Test
    void admin_endpoints_should_reject_anonymous_and_user_role_with_o2101() {
        for (String path : List.of("/dashboard/overview", "/dashboard/trend", "/dashboard/todos",
                "/audit-logs?page=1&size=10", "/configs")) {
            Resp anonResp = get(rest, port, path, anon());
            assertThat(anonResp.status()).as("匿名 %s", path).isEqualTo(403);
            assertThat(anonResp.codeText()).isEqualTo("O2101");
            Resp userResp = get(rest, port, path, user(1));
            assertThat(userResp.status()).as("USER %s", path).isEqualTo(403);
            assertThat(userResp.codeText()).isEqualTo("O2101");
        }
        Resp writeForbidden = send(rest, port, "PUT", "/configs/register.enabled", user(1),
                Map.of("value", "true"));
        assertThat(writeForbidden.codeText()).isEqualTo("O2101");
    }
}
