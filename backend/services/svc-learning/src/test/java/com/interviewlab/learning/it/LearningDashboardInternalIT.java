package com.interviewlab.learning.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.api.contract.dto.RouteSnapDTO;
import com.interviewlab.learning.LearningServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 仪表盘/工作台/internal 聚合 IT（L16/L17/L18/L19/L21，06 §2 必测：
 * 图表口径与零除保护的数据面断言；种子见 sql/seed-learn-dashboard.sql；
 * 路线名称/分母经 HTTP 级 routesBatch 桩真实化）。
 */
@SpringBootTest(classes = LearningServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-learn-tables.sql", "/sql/seed-learn-dashboard.sql"})
class LearningDashboardInternalIT extends LearningITSupport {

    @LocalServerPort
    private int port;

    private static final StubBankServer BANK = StubBankServer.start();

    @DynamicPropertySource
    static void feignStubUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.openfeign.client.config.bankInternalClient.url",
                () -> "http://127.0.0.1:" + BANK.port());
    }

    private RestTemplate rest;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @BeforeEach
    void setUp() {
        rest = buildClient();
        BANK.reset();
        // B31 分类快照：901/903 → 集合(11)，902 → 并发(12)（radar 数据面）
        BANK.putSnapAll(
                new QuestionSnapDTO(901L, "题901", 2, "java", 11L, "集合", 1),
                new QuestionSnapDTO(902L, "题902", 2, "java", 12L, "并发", 1),
                new QuestionSnapDTO(903L, "题903", 1, "java", 11L, "集合", 1));
        // 路线结构：route5「Java 后端进阶」覆盖 901/902 + 未开始 905（分母 3）；
        // route6「前端基础」覆盖 903（分母 1）
        BANK.putRoute(new RouteSnapDTO(5L, "Java 后端进阶", List.of(
                new RouteSnapDTO.Stage(501L, "集合", List.of(901L, 902L, 905L)))));
        BANK.putRoute(new RouteSnapDTO(6L, "前端基础", List.of(
                new RouteSnapDTO.Stage(601L, "HTML", List.of(903L)))));
    }

    @Test
    void l16_dashboard_should_aggregate_counters_heatmap_trend_radar() {
        Resp dashboard = get(rest, port, "/dashboard", user(101));
        assertThat(dashboard.status()).isEqualTo(200);
        assertThat(dashboard.data().get("totalLearned").asLong()).isEqualTo(2);
        assertThat(dashboard.data().get("reviewingCount").asLong()).isEqualTo(1);
        assertThat(dashboard.data().get("wrongOpen").asLong()).isEqualTo(1);
        assertThat(dashboard.data().get("favoriteCount").asLong()).isEqualTo(3);
        assertThat(dashboard.data().get("noteCount").asLong()).isEqualTo(1);
        assertThat(dashboard.data().get("streakDays").asInt()).isEqualTo(2);

        // heatmap 90d：末位=今日（1 题），倒数第二=昨日（2 题）
        JsonNode heatmap = dashboard.data().get("heatmap");
        assertThat(heatmap.size()).isEqualTo(90);
        assertThat(heatmap.get(89).get("date").asText()).isEqualTo(DAY.format(LocalDate.now()));
        assertThat(heatmap.get(89).get("count").asLong()).isEqualTo(1);
        assertThat(heatmap.get(88).get("count").asLong()).isEqualTo(2);
        assertThat(heatmap.get(0).get("count").asLong()).isZero();

        // trend 30d：今日 {learned:1, reviews:1}
        JsonNode trend = dashboard.data().get("trend");
        assertThat(trend.size()).isEqualTo(30);
        assertThat(trend.get(29).get("date").asText()).isEqualTo(DAY.format(LocalDate.now()));
        assertThat(trend.get(29).get("learned").asLong()).isEqualTo(1);
        assertThat(trend.get(29).get("reviews").asLong()).isEqualTo(1);
        assertThat(trend.get(28).get("learned").asLong()).isEqualTo(1);
        assertThat(trend.get(28).get("reviews").asLong()).isEqualTo(1);

        // categoryRadar：集合 2/2=100.0；并发 0/1=0.0（零除保护：分母恒>0）
        JsonNode radar = dashboard.data().get("categoryRadar");
        assertThat(radar.size()).isEqualTo(2);
        assertThat(radar.get(0).get("categoryName").asText()).isEqualTo("集合");
        assertThat(radar.get(0).get("masterRate").asDouble()).isEqualTo(100.0);
        assertThat(radar.get(1).get("categoryName").asText()).isEqualTo("并发");
        assertThat(radar.get(1).get("masterRate").asDouble()).isEqualTo(0.0);
    }

    @Test
    void l17_workbench_should_surface_continue_review_weak_favorites_routes() {
        Resp workbench = get(rest, port, "/workbench", user(101));
        assertThat(workbench.status()).isEqualTo(200);
        // continueQuestion：最近未掌握（902 待复习，last_read 昨日）
        assertThat(workbench.data().get("continueQuestion").get("questionId").asLong()).isEqualTo(902);
        assertThat(workbench.data().get("continueQuestion").get("title").asText()).isEqualTo("题902");
        // todayReview：仅 902 到期
        assertThat(workbench.data().get("todayReview").get("dueCount").asLong()).isEqualTo(1);
        // weakCategories（L17 契约字段 name）：并发 0.0 最弱在前，≤3
        JsonNode weak = workbench.data().get("weakCategories");
        assertThat(weak.size()).isLessThanOrEqualTo(3);
        assertThat(weak.get(0).get("name").asText()).isEqualTo("并发");
        assertThat(weak.get(0).get("masterRate").asDouble()).isEqualTo(0.0);
        // recentFavorites ×≤5
        assertThat(workbench.data().get("recentFavorites").size()).isEqualTo(3);
        // routeProgress：真实结构名称 + 结构分母比例（route5: 1/3=33.3，未开始 905 计入）
        JsonNode routes = workbench.data().get("routeProgress");
        assertThat(routes.size()).isEqualTo(2);
        assertThat(routes.get(0).get("routeId").asLong()).isEqualTo(5);
        assertThat(routes.get(0).get("name").asText()).isEqualTo("Java 后端进阶");
        assertThat(routes.get(0).get("doneRate").asDouble()).isEqualTo(33.3);
        assertThat(routes.get(1).get("routeId").asLong()).isEqualTo(6);
        assertThat(routes.get(1).get("name").asText()).isEqualTo("前端基础");
        assertThat(routes.get(1).get("doneRate").asDouble()).isEqualTo(0.0);
        // streak/totalLearned
        assertThat(workbench.data().get("streakDays").asInt()).isEqualTo(2);
        assertThat(workbench.data().get("totalLearned").asLong()).isEqualTo(2);
    }

    @Test
    void l18_internal_summary_should_expose_weak_categories_for_ai() {
        Resp summary = get(rest, port, "/internal/learning/summary?userId=101", anon());
        assertThat(summary.status()).isEqualTo(200);
        assertThat(summary.data().get("learnedCount").asLong()).isEqualTo(2);
        assertThat(summary.data().get("streakDays").asInt()).isEqualTo(2);
        JsonNode weak = summary.data().get("weakCategories");
        assertThat(weak.size()).isLessThanOrEqualTo(3);
        assertThat(weak.get(0).get("categoryId").asLong()).isEqualTo(12);
        assertThat(weak.get(0).get("name").asText()).isEqualTo("并发");
    }

    @Test
    void l19_internal_stats_should_aggregate_global_counters() {
        Resp stats = get(rest, port, "/internal/learning/stats/summary", anon());
        assertThat(stats.status()).isEqualTo(200);
        // activeUsers7d：101（学习+复习）∪ 102（仅复习）= 2
        assertThat(stats.data().get("activeUsers7d").asLong()).isEqualTo(2);
        assertThat(stats.data().get("learnedTotal").asLong()).isEqualTo(2);
        assertThat(stats.data().get("todayLearned").asLong()).isEqualTo(1);
        assertThat(stats.data().get("wrongTotal").asLong()).isEqualTo(1);
        assertThat(stats.data().get("favoriteTotal").asLong()).isEqualTo(3);
    }

    @Test
    void l21_internal_trend_should_fill_days_and_guard_range() {
        Resp trend = get(rest, port, "/internal/learning/stats/trend?days=3", anon());
        assertThat(trend.status()).isEqualTo(200);
        JsonNode items = trend.data();
        assertThat(items.size()).isEqualTo(3);
        // 前天 0（0 填充）；昨日=1 创建+1 掌握+2 复习=4；今日=2 创建+1 掌握+1 复习=4
        assertThat(items.get(0).get("learnOps").asLong()).isZero();
        assertThat(items.get(1).get("learnOps").asLong()).isEqualTo(4);
        assertThat(items.get(2).get("learnOps").asLong()).isEqualTo(4);
        assertThat(items.get(2).get("date").asText()).isEqualTo(DAY.format(LocalDate.now()));

        // days 越界 → G0101（契约 days≤90）
        Resp tooMany = get(rest, port, "/internal/learning/stats/trend?days=91", anon());
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(tooMany.codeText()).isEqualTo("G0101");
    }

    @Test
    void aggregates_should_degrade_to_local_snapshots_when_bank_down() {
        // bank 降级（HTTP 桩 503）：radar/weak 为空数组；routeProgress 回落本地已知行
        // （名称「路线 #id」+ 本地分母：route5 1/2=50.0，route6 0/1=0.0），其余本地口径不受影响
        BANK.setDegraded(true);
        Resp dashboard = get(rest, port, "/dashboard", user(101));
        assertThat(dashboard.status()).isEqualTo(200);
        assertThat(dashboard.data().get("categoryRadar").size()).isZero();
        assertThat(dashboard.data().get("totalLearned").asLong()).isEqualTo(2);
        assertThat(dashboard.data().get("streakDays").asInt()).isEqualTo(2);

        Resp workbench = get(rest, port, "/workbench", user(101));
        assertThat(workbench.status()).isEqualTo(200);
        JsonNode routes = workbench.data().get("routeProgress");
        assertThat(routes.size()).isEqualTo(2);
        assertThat(routes.get(0).get("name").asText()).isEqualTo("路线 #5");
        assertThat(routes.get(0).get("doneRate").asDouble()).isEqualTo(50.0);
        assertThat(routes.get(1).get("name").asText()).isEqualTo("路线 #6");
        assertThat(routes.get(1).get("doneRate").asDouble()).isEqualTo(0.0);
    }
}
