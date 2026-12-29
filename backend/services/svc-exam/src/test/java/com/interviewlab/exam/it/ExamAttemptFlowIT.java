package com.interviewlab.exam.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.PositionSnapDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.exam.ExamServiceApplication;
import com.interviewlab.exam.entity.ExamAttempt;
import com.interviewlab.exam.mapper.AttemptAnswerMapper;
import com.interviewlab.exam.mapper.ExamAttemptMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 考试全流程 IT（E2~E9，06 §2/§7：J4 断言面 + 评分公式数据面）：
 * 开考→暂存→自评→交卷→报告；交卷后改答案 409 E4101；重复开考 409 E4102；
 * 非本人 404 防枚举；弃考后可再开考（同用户单场进行中口径）。
 * 跨服务桩：HTTP 级 StubBankServer（真实 Feign 栈）。
 */
@SpringBootTest(classes = ExamServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-exam-tables.sql")
class ExamAttemptFlowIT extends ExamITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private ExamAttemptMapper examAttemptMapper;

    @Autowired
    private AttemptAnswerMapper attemptAnswerMapper;

    @MockBean
    private OpsAuditInternalClient opsAuditInternalClient;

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
        BANK.setPositions(new PositionSnapDTO(1L, "java", 1), new PositionSnapDTO(2L, "frontend", 1));
        stubAuditOk(opsAuditInternalClient);
    }

    private static QuestionSnapDTO snap(long id, String title, int difficulty, long categoryId,
                                        String category) {
        return new QuestionSnapDTO(id, title, difficulty, "java", categoryId, category, 1);
    }

    /** 建卷（管理员，单条目 3 题：集合分类）。 */
    private long createPaper() {
        BANK.putSnapAll(
                snap(1, "HashMap 底层", 2, 11, "集合"),
                snap(2, "线程池参数", 3, 11, "集合"),
                snap(3, "TCP 握手", 2, 11, "集合"));
        Resp created = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "Java 模拟卷", "positionId", 1, "mode", "RANDOM",
                        "config", Map.of("durationMin", 30,
                                "items", List.of(Map.of("categoryId", 11, "count", 3)))));
        assertThat(created.status()).as("建卷应成功: %s", created.body()).isEqualTo(200);
        return created.data().get("id").asLong();
    }

    @Test
    void j4_full_flow_start_draft_rate_submit_report() {
        long paperId = createPaper();

        // E2 开考：题面即开即得（快照渲染，无答案字段）；B32 随机抽题顺序不定 → 按集合断言
        Resp start = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        assertThat(start.status()).isEqualTo(200);
        long attemptId = start.data().get("attemptId").asLong();
        assertThat(start.data().get("durationMin").asInt()).isEqualTo(30);
        assertThat(start.data().get("questions").size()).isEqualTo(3);
        java.util.List<String> titles = new java.util.ArrayList<>();
        start.data().get("questions").forEach(q -> titles.add(q.get("title").asText()));
        assertThat(titles).containsExactlyInAnyOrder("HashMap 底层", "线程池参数", "TCP 握手");
        assertThat(start.data().get("questions").get(0).has("stem")).isFalse();

        // E3 详情（进行中：content 空/selfRating=-1）
        Resp detail = get(rest, port, "/attempts/" + attemptId, user(1));
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.data().get("attempt").get("status").asText()).isEqualTo("ONGOING");
        assertThat(detail.data().get("attempt").get("score").isNull()).isTrue();
        assertThat(detail.data().get("questions").get(0).get("selfRating").asInt()).isEqualTo(-1);

        // E4 暂存 ×2（同字段覆盖）
        Resp save1 = send(rest, port, "PUT",
                "/attempts/" + attemptId + "/answers/1", user(1), Map.of("content", "数组+链表"));
        assertThat(save1.status()).isEqualTo(200);
        assertThat(save1.data().get("savedAt").asText()).contains("-");
        send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/1", user(1),
                Map.of("content", "数组+链表+红黑树（1.8）"));

        // E5 自评：题目1=掌握(2)、题目2=模糊(1)、题目3 未评
        assertThat(send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/1/rating",
                user(1), Map.of("selfRating", 2)).data().get("selfRating").asInt()).isEqualTo(2);
        assertThat(send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/2/rating",
                user(1), Map.of("selfRating", 1)).data().get("selfRating").asInt()).isEqualTo(1);
        // 非法评分 → G0101（@Min/@Max）
        Resp badRating = send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/1/rating",
                user(1), Map.of("selfRating", 3));
        assertThat(badRating.status()).isEqualTo(400);
        assertThat(badRating.codeText()).isEqualTo("G0101");
        // 场外题目 → 404 E3101
        Resp alienQuestion = send(rest, port, "PUT",
                "/attempts/" + attemptId + "/answers/999/rating", user(1), Map.of("selfRating", 2));
        assertThat(alienQuestion.status()).isEqualTo(404);
        assertThat(alienQuestion.codeText()).isEqualTo("E3101");

        // E6 交卷：score=Σ(10×{2→1,1→0.6,未评→0})/3×10 = 53.3；rated=2 unrated=1
        Resp submit = send(rest, port, "POST", "/attempts/" + attemptId + "/submit", user(1), null);
        assertThat(submit.status()).isEqualTo(200);
        assertThat(submit.data().get("attemptId").asLong()).isEqualTo(attemptId);
        assertThat(submit.data().get("score").decimalValue().compareTo(new BigDecimal("53.3"))).isZero();
        assertThat(submit.data().get("ratedCount").asInt()).isEqualTo(2);
        assertThat(submit.data().get("unratedCount").asInt()).isEqualTo(1);

        // J4 断言：交卷后改答案 → 409 E4101
        Resp afterSubmitWrite = send(rest, port, "PUT",
                "/attempts/" + attemptId + "/answers/3", user(1), Map.of("content", "迟到的答案"));
        assertThat(afterSubmitWrite.status()).isEqualTo(409);
        assertThat(afterSubmitWrite.codeText()).isEqualTo("E4101");

        // E5/E6 补评口径（05 E6「报告页可补评」合法侧，rev-style V5）：
        // 交卷后未评题（q3）允许补评一次，score 联动重算
        Resp supplement = send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/3/rating",
                user(1), Map.of("selfRating", 2));
        assertThat(supplement.status()).as("交卷后未评题可补评").isEqualTo(200);
        assertThat(supplement.data().get("selfRating").asInt()).isEqualTo(2);

        // 交卷后禁改面：已评题（q1）再评 → E4101；已补评题（q3）再评 → E4101
        assertThat(send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/1/rating",
                user(1), Map.of("selfRating", 1)).codeText()).isEqualTo("E4101");
        assertThat(send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/3/rating",
                user(1), Map.of("selfRating", 1)).codeText()).isEqualTo("E4101");
        assertThat(send(rest, port, "POST", "/attempts/" + attemptId + "/submit", user(1), null)
                .codeText()).as("重复交卷 409 E4101").isEqualTo("E4101");
        assertThat(send(rest, port, "POST", "/attempts/" + attemptId + "/abandon", user(1), null)
                .codeText()).isEqualTo("E4101");

        // E8 报告：分类得分率（补评联动重算：集合 3 题 (1.0+0.6+1.0)/3 = 86.7）
        Resp report = get(rest, port, "/attempts/" + attemptId + "/report", user(1));
        assertThat(report.status()).isEqualTo(200);
        assertThat(report.data().get("score").decimalValue().compareTo(new BigDecimal("86.7"))).isZero();
        JsonNode byCategory = report.data().get("byCategory");
        assertThat(byCategory.size()).isEqualTo(1);
        assertThat(byCategory.get(0).get("categoryName").asText()).isEqualTo("集合");
        assertThat(byCategory.get(0).get("rate").asDouble()).isEqualTo(86.7);
        assertThat(report.data().get("items").size()).isEqualTo(3);
        // 补评落面：q3（题目 id=3）selfRating=2（B32 抽样顺序不定，按 questionId 定位）
        JsonNode q3Item = null;
        for (JsonNode item : report.data().get("items")) {
            if (item.get("questionId").asLong() == 3L) {
                q3Item = item;
            }
        }
        assertThat(q3Item).isNotNull();
        assertThat(q3Item.get("selfRating").asInt()).isEqualTo(2);

        // 落库面：status=SUBMITTED + duration_sec 非空
        ExamAttempt attempt = examAttemptMapper.selectById(attemptId);
        assertThat(attempt.getStatus()).isEqualTo("SUBMITTED");
        assertThat(attempt.getDurationSec()).isNotNull();
        assertThat(attempt.getSubmitAt()).isNotNull();
    }

    @Test
    void e4102_second_start_must_conflict_and_owner_scoped_404() {
        long paperId = createPaper();
        Resp start = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        long attemptId = start.data().get("attemptId").asLong();

        // J4 断言：重复开考 → 409 E4102（同用户任一进行中场次）
        Resp second = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.codeText()).isEqualTo("E4102");

        // 非本人访问 → 404 E3101（防枚举）
        Resp otherUser = get(rest, port, "/attempts/" + attemptId, user(2));
        assertThat(otherUser.status()).isEqualTo(404);
        assertThat(otherUser.codeText()).isEqualTo("E3101");
        Resp otherReport = get(rest, port, "/attempts/" + attemptId + "/report", user(2));
        assertThat(otherReport.status()).isEqualTo(404);

        // 下架卷再开考 → 404 E3101（E1 仅上架可见；E2 校验）
        send(rest, port, "PUT", "/admin/papers/" + paperId + "/status?status=0", admin(), null);
        assertThat(send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(2), null)
                .codeText()).isEqualTo("E3101");
        // 不存在卷 → E3101
        assertThat(send(rest, port, "POST", "/papers/424242/attempts", user(2), null)
                .codeText()).isEqualTo("E3101");
        // 重新上架（供弃考后再开考）
        assertThat(send(rest, port, "PUT", "/admin/papers/" + paperId + "/status?status=1",
                admin(), null).status()).isEqualTo(200);

        // 弃考后可再开考（E7 + 单场进行中口径）
        Resp abandon = send(rest, port, "POST", "/attempts/" + attemptId + "/abandon", user(1), null);
        assertThat(abandon.status()).isEqualTo(200);
        assertThat(abandon.data().get("status").asText()).isEqualTo("ABANDONED");
        Resp restart = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        assertThat(restart.status()).as("弃考后可再开考").isEqualTo(200);
        // 旧场次写答案 → E4101（弃考同态冻结）
        Resp staleWrite = send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/1",
                user(1), Map.of("content", "x"));
        assertThat(staleWrite.codeText()).isEqualTo("E4101");
        // 弃考再弃考 → E4101
        assertThat(send(rest, port, "POST", "/attempts/" + attemptId + "/abandon", user(1), null)
                .codeText()).isEqualTo("E4101");
    }

    @Test
    void e9_attempt_list_should_filter_status_and_guard_enum() {
        long paperId = createPaper();
        Resp start = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        long attemptId = start.data().get("attemptId").asLong();
        send(rest, port, "POST", "/attempts/" + attemptId + "/submit", user(1), null);

        // E9 列表（status 过滤 + 非本人隔离）
        Resp submitted = get(rest, port, "/attempts?page=1&size=10&status=SUBMITTED", user(1));
        assertThat(submitted.status()).isEqualTo(200);
        assertThat(submitted.data().get("total").asLong()).isEqualTo(1);
        assertThat(submitted.data().get("list").get(0).get("paperName").asText()).isEqualTo("Java 模拟卷");
        assertThat(submitted.data().get("list").get(0).get("score").decimalValue()
                .compareTo(new BigDecimal("0.0"))).isEqualTo(0);

        Resp ongoing = get(rest, port, "/attempts?page=1&size=10&status=ONGOING", user(1));
        assertThat(ongoing.data().get("total").asLong()).isZero();
        Resp otherUser = get(rest, port, "/attempts?page=1&size=10", user(2));
        assertThat(otherUser.data().get("total").asLong()).isZero();

        // 非法 status → G0101
        Resp bad = get(rest, port, "/attempts?page=1&size=10&status=DONE", user(1));
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.codeText()).isEqualTo("G0101");
    }
}
