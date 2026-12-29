package com.interviewlab.learning.it;

import com.interviewlab.api.contract.dto.QuestionBriefDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 扫描截断回归（rev-qual F5：cap 截断行为无测试钉住）：
 * {@code v2.learning.l1-bank-scan-cap=2}（本类专用 context）+ 桩 4 题上架 →
 * unlearned 列表按<b>截断宇宙</b>渲染：total=2、items=2（不越 cap 收集）、
 * 第 2 页无假页数据；learned/reviewing 富化扫描同受 cap 约束。
 */
@SpringBootTest(classes = LearningServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-learn-tables.sql")
class LearningUnlearnedCapIT extends LearningITSupport {

    @LocalServerPort
    private int port;

    private static final StubBankServer BANK = StubBankServer.start();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.openfeign.client.config.bankInternalClient.url",
                () -> "http://127.0.0.1:" + BANK.port());
        // 截断上限压到 2（生产默认 2000）：收集循环内硬止损（rev-arch F6 随附改进）
        registry.add("v2.learning.l1-bank-scan-cap", () -> "2");
    }

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
        BANK.reset();
        // 4 题上架（> cap=2）：q21~q24 全部 java/cat-a
        BANK.putBriefAll(
                brief(21L, "题21", 1, "java", "cat-a", 10),
                brief(22L, "题22", 2, "java", "cat-a", 20),
                brief(23L, "题23", 2, "java", "cat-a", 30),
                brief(24L, "题24", 3, "java", "cat-a", 40));
        // 写路径 B31 快照（L6 需要）
        BANK.putSnapAll(new QuestionSnapDTO(21L, "快照21", 1, "java", 11L, "cat-a", 1));
    }

    private static QuestionBriefDTO brief(long id, String title, int difficulty, String position,
                                          String categorySlug, int viewCount) {
        return new QuestionBriefDTO(id, title, difficulty, 2,
                List.of("标签" + id), List.of("企业B"), position, categorySlug, "kp-" + id, viewCount);
    }

    @Test
    void l1_unlearned_should_truncate_to_cap_without_phantom_page() {
        Resp page1 = get(rest, port, "/questions?page=1&size=10&learnStatus=unlearned", user(1));
        assertThat(page1.status()).isEqualTo(200);
        // 截断宇宙口径：total=cap（WARN 截断），返回条目不越上限
        assertThat(page1.data().get("total").asLong())
                .as("total 为截断后宇宙口径（≤cap），无假分页").isEqualTo(2);
        assertThat(page1.data().get("list").size()).isEqualTo(2);

        // 第 2 页：截断宇宙内无更多数据（不越页）
        Resp page2 = get(rest, port, "/questions?page=2&size=10&learnStatus=unlearned", user(1));
        assertThat(page2.status()).isEqualTo(200);
        assertThat(page2.data().get("total").asLong()).isEqualTo(2);
        assertThat(page2.data().get("list").size()).isZero();
    }

    @Test
    void l1_learned_enrichment_scan_should_respect_cap() {
        // 已学 1 题（经真实 L6 写入）→ learned 列表富化扫描同样受 cap 约束：
        // cap 截断宇宙含题 21 → 富化渲染（题21）；不含 → 本地快照降级渲染（快照21）；
        // 两种口径 total=1、条目不丢（recorded 列表以本地记录为分母）
        assertThat(send(rest, port, "PUT", "/records/21", user(1),
                Map.of("status", 1)).status()).isEqualTo(200);
        Resp learned = get(rest, port, "/questions?page=1&size=10&learnStatus=learned", user(1));
        assertThat(learned.status()).isEqualTo(200);
        assertThat(learned.data().get("total").asLong()).isEqualTo(1);
        assertThat(learned.data().get("list").size()).isEqualTo(1);
        assertThat(learned.data().get("list").get(0).get("id").asLong()).isEqualTo(21);
        assertThat(learned.data().get("list").get(0).get("learnStatus").asText()).isEqualTo("learned");
        String title = learned.data().get("list").get(0).get("title").asText();
        assertThat(title).as("富化（题21）或降级快照（快照21）渲染，条目必在")
                .isIn("题21", "快照21");
    }
}
