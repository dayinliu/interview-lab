package com.interviewlab.ai.it;

import com.interviewlab.ai.AiServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;

import static com.interviewlab.ai.it.AiITSupport.admin;
import static com.interviewlab.ai.it.AiITSupport.get;
import static com.interviewlab.ai.it.AiITSupport.resetAiRedisKeys;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-AI4 统计（I14/I15，svc-admin O1/O2 数据源）：与 seed 库实数对账
 * （06 M6 门禁「驾驶舱数字与库实数对账断言」的 ai 侧口径）；days 边界 G0101；
 * 缺失日补 0。
 */
@SpringBootTest(classes = AiServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-ai-tables.sql", "/sql/seed-ai.sql"})
class AiStatsIT extends AiITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    private RestTemplate rest;

    @MockBean
    private com.interviewlab.api.contract.client.BankInternalClient bankClient;
    @MockBean
    private com.interviewlab.api.contract.client.LearningInternalClient learningClient;
    @MockBean
    private com.interviewlab.api.contract.client.OpsAuditInternalClient auditClient;

    static final StubUpstreamServer STUB = new StubUpstreamServer();

    @DynamicPropertySource
    static void stubProps(DynamicPropertyRegistry registry) throws IOException {
        int stubPort = STUB.start();
        registry.add("v2.ai.upstream.api-key", () -> "it-stub-key");
        registry.add("v2.ai.upstream.base-url", () -> "http://127.0.0.1:" + stubPort);
        registry.add("v2.ai.upstream.sentinel-resource", () -> "it-upstream-stats");
        // 本上下文不做熔断/限流行为断言 → 参数放大防误触发
        registry.add("v2.ai.upstream.breaker-min-request-amount", () -> "1000");
        registry.add("v2.ai.upstream.rate-limit-per-min", () -> "10000");
    }

    @BeforeEach
    void setUp() {
        rest = buildClient();
        resetAiRedisKeys(redis);
    }

    @Test
    void stats_summary_and_trend_should_reconcile_with_seeded_rows() {
        // seed：昨日 assistant×1（50+60=110 tokens）+ 今日 assistant×1（30+40=70 tokens）；
        // 今日消息：id=3 session 101 assistant「HashMap 扩容……」；昨日：id=2 session 102
        Resp summary = get(rest, port, "/internal/ai/stats/summary", admin());
        assertThat(summary.status()).isEqualTo(200);
        assertThat(summary.data().get("todayCalls").asLong()).isEqualTo(1);
        assertThat(summary.data().get("todayTokens").asLong()).isEqualTo(70);
        // seed：CHAT 会话 101 status=1 进行中（102 已结束=2）
        assertThat(summary.data().get("activeSessions").asLong()).isEqualTo(1);

        Resp trend = get(rest, port, "/internal/ai/stats/trend?days=3", admin());
        assertThat(trend.status()).isEqualTo(200);
        assertThat(trend.data()).hasSize(3);
        java.time.format.DateTimeFormatter fmt =
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd");
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        assertThat(trend.data().get(0).get("date").asText())
                .isEqualTo(today.minusDays(2).format(fmt));
        assertThat(trend.data().get(0).get("aiCalls").asLong()).isZero();
        assertThat(trend.data().get(1).get("date").asText())
                .isEqualTo(today.minusDays(1).format(fmt));
        assertThat(trend.data().get(1).get("aiCalls").asLong()).isEqualTo(1);
        assertThat(trend.data().get(2).get("date").asText()).isEqualTo(today.format(fmt));
        assertThat(trend.data().get(2).get("aiCalls").asLong()).isEqualTo(1);
    }

    @Test
    void stats_trend_should_reject_days_over_90_with_g0101() {
        Resp over = get(rest, port, "/internal/ai/stats/trend?days=91", admin());
        assertThat(over.status()).isEqualTo(400);
        assertThat(over.codeText()).isEqualTo("G0101");

        Resp edge = get(rest, port, "/internal/ai/stats/trend?days=90", admin());
        assertThat(edge.status()).isEqualTo(200);
        assertThat(edge.data()).hasSize(90);
    }

    @Test
    void internal_endpoints_should_reject_external_forward_headers_via_internal_filter() {
        org.springframework.http.HttpHeaders headers = admin();
        headers.set("X-Forwarded-For", "1.2.3.4");
        Resp rejected = get(rest, port, "/internal/ai/stats/summary", headers);
        assertThat(rejected.status()).isEqualTo(403);
        assertThat(rejected.codeText()).isEqualTo("O2101");
    }
}
