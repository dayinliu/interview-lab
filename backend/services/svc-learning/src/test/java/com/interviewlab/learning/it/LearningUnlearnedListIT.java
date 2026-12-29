package com.interviewlab.learning.it;

import com.fasterxml.jackson.databind.JsonNode;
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
 * L1 unlearned 联合列表专项回归（契约增补 questionBriefs 后，2026-12-29）：
 * 未学习<b>含无记录的题</b>（bank 上架题 ∖ 已学/待复习记录）；过滤先于分页、
 * total 跨页准确（不能只看当前页）；完整简要字段（frequency/tags/enterpriseTags/
 * categorySlug/knowledgeSlug/viewCount）；position/category 由 bank 侧先滤；
 * 批量避免 N+1（每页一次 Feign）；bank 降级回落本地显式未学记录。
 */
@SpringBootTest(classes = LearningServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-learn-tables.sql")
class LearningUnlearnedListIT extends LearningITSupport {

    @LocalServerPort
    private int port;

    private static final StubBankServer BANK = StubBankServer.start();

    @DynamicPropertySource
    static void feignStubUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.openfeign.client.config.bankInternalClient.url",
                () -> "http://127.0.0.1:" + BANK.port());
    }

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
        BANK.reset();
        // bank 上架题：q11~q15 java（cat-a/cat-b），q16 frontend（L1 无记录题数据面）
        BANK.putBriefAll(
                brief(11L, "题11", 1, "java", "cat-a", 10),
                brief(12L, "题12", 2, "java", "cat-a", 20),
                brief(13L, "题13", 2, "java", "cat-b", 30),
                brief(14L, "题14", 3, "java", "cat-b", 40),
                brief(15L, "题15", 2, "java", "cat-a", 50),
                brief(16L, "题16", 1, "frontend", "html", 60));
        // 写路径 B31 快照（L6 需要）
        BANK.putSnapAll(
                new QuestionSnapDTO(11L, "快照11", 1, "java", 11L, "cat-a", 1),
                new QuestionSnapDTO(12L, "快照12", 2, "java", 11L, "cat-a", 1));
    }

    private static QuestionBriefDTO brief(long id, String title, int difficulty, String position,
                                          String categorySlug, int viewCount) {
        return new QuestionBriefDTO(id, title, difficulty, 2,
                List.of("标签" + id), List.of("企业B"), position, categorySlug, "kp-" + id, viewCount);
    }

    @Test
    void l1_unlearned_should_include_unrecorded_questions_with_accurate_total() {
        // 铺底：q11 已学、q12 待复习（经真实 API 写入）
        assertThat(send(rest, port, "PUT", "/records/11", user(1),
                Map.of("status", 1)).status()).isEqualTo(200);
        assertThat(send(rest, port, "PUT", "/records/12", user(1),
                Map.of("status", 2)).status()).isEqualTo(200);

        // unlearned：bank 6 题 − 已学/待复习 2 题 = 4（含全部无记录题 q13~q16），total 跨页准确
        Resp all = get(rest, port, "/questions?page=1&size=10&learnStatus=unlearned", user(1));
        assertThat(all.status()).isEqualTo(200);
        assertThat(all.data().get("total").asLong()).isEqualTo(4);
        assertThat(all.data().get("list").size()).isEqualTo(4);
        List<Long> ids = new java.util.ArrayList<>();
        all.data().get("list").forEach(n -> ids.add(n.get("id").asLong()));
        assertThat(ids).containsExactlyInAnyOrder(13L, 14L, 15L, 16L);

        // 过滤先于分页：page=1&size=2 → 2 条 + total=4；page=2&size=2 → 剩余 2 条
        Resp page1 = get(rest, port, "/questions?page=1&size=2&learnStatus=unlearned", user(1));
        assertThat(page1.data().get("total").asLong()).isEqualTo(4);
        assertThat(page1.data().get("list").size()).isEqualTo(2);
        Resp page2 = get(rest, port, "/questions?page=2&size=2&learnStatus=unlearned", user(1));
        assertThat(page2.data().get("total").asLong()).isEqualTo(4);
        assertThat(page2.data().get("list").size()).isEqualTo(2);
        assertThat(page2.data().get("list").get(0).get("id").asLong())
                .isNotEqualTo(page1.data().get("list").get(0).get("id").asLong());

        // position 由 bank 侧先滤：frontend 仅 q16
        Resp frontend = get(rest, port,
                "/questions?page=1&size=10&learnStatus=unlearned&position=frontend", user(1));
        assertThat(frontend.data().get("total").asLong()).isEqualTo(1);
        assertThat(frontend.data().get("list").get(0).get("id").asLong()).isEqualTo(16);

        // category（slug）由 bank 侧先滤：cat-b → q13,q14，total=2 准确
        Resp catB = get(rest, port,
                "/questions?page=1&size=1&learnStatus=unlearned&category=cat-b", user(1));
        assertThat(catB.status()).isEqualTo(200);
        assertThat(catB.data().get("total").asLong()).isEqualTo(2);
        assertThat(catB.data().get("list").size()).isEqualTo(1);

        // 完整简要字段
        JsonNode item = all.data().get("list").get(0);
        assertThat(item.get("learnStatus").asText()).isEqualTo("unlearned");
        assertThat(item.get("frequency").asInt()).isEqualTo(2);
        assertThat(item.get("tags").get(0).asText()).startsWith("标签");
        assertThat(item.get("enterpriseTags").get(0).asText()).isEqualTo("企业B");
        assertThat(item.get("categorySlug").asText()).startsWith("cat");
        assertThat(item.get("knowledgeSlug").asText()).startsWith("kp-");
        assertThat(item.get("viewCount").asInt()).isGreaterThan(0);
    }

    @Test
    void l1_unlearned_should_degrade_to_local_records_when_bank_down() {
        // 先正常铺底一条显式未学记录（L7 阅读建 status=0 记录）
        BANK.putSnap(new QuestionSnapDTO(11L, "快照11", 1, "java", 11L, "cat-a", 1));
        assertThat(send(rest, port, "POST", "/records/11/read", user(1), null).status()).isEqualTo(200);

        BANK.setDegraded(true);
        Resp degraded = get(rest, port, "/questions?page=1&size=10&learnStatus=unlearned", user(1));
        assertThat(degraded.status()).as("bank 降级仍可用（本地显式未学回落）").isEqualTo(200);
        assertThat(degraded.data().get("total").asLong()).isEqualTo(1);
        assertThat(degraded.data().get("list").get(0).get("id").asLong()).isEqualTo(11);
        assertThat(degraded.data().get("list").get(0).get("title").asText()).isEqualTo("快照11");
        assertThat(degraded.data().get("list").get(0).get("learnStatus").asText()).isEqualTo("unlearned");
    }
}
