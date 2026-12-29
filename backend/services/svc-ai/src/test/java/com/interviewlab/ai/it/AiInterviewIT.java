package com.interviewlab.ai.it;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.interviewlab.ai.it.AiITSupport.SseEvent;
import static com.interviewlab.ai.it.AiITSupport.StubUpstreamServer.Mode;
import static com.interviewlab.ai.it.AiITSupport.get;
import static com.interviewlab.ai.it.AiITSupport.postSse;
import static com.interviewlab.ai.it.AiITSupport.resetAiRedisKeys;
import static com.interviewlab.ai.it.AiITSupport.send;
import static com.interviewlab.ai.it.AiITSupport.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * T-AI3 模拟面试全链路（J6 服务端等价）：
 * I9 SSE 首问 done{sessionId,interviewId,rounds,firstQuestion} + 面试配额消耗；
 * I10 两轮应答（点评+问题标记解析、末轮 finished）；I11 finish → SCORING；
 * I12 轮询至 DONE（四维分数，J6 断言要点）；上游失败 → 本地启发式降级仍 DONE
 * （熔断降级真实断言）；A3101 他人会话；面试配额耗尽 A5101。
 */
@SpringBootTest(classes = AiServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-ai-tables.sql")
class AiInterviewIT extends AiITSupport {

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
        registry.add("v2.ai.upstream.sentinel-resource", () -> "it-upstream-interview");
        registry.add("v2.ai.upstream.breaker-min-request-amount", () -> "1000");
        registry.add("v2.ai.upstream.rate-limit-per-min", () -> "10000");
    }

    @BeforeEach
    void setUp() {
        rest = buildClient();
        resetAiRedisKeys(redis);
        STUB.mode = Mode.STREAM;
        // L18 弱项注入桩：两个弱项分类
        when(learningClient.summary(org.mockito.ArgumentMatchers.anyLong())).thenReturn(
                com.interviewlab.common.web.Result.ok(new com.interviewlab.api.contract.dto.LearningSummaryDTO(
                        12, 5, List.of(
                        new com.interviewlab.api.contract.dto.WeakCategoryDTO(3L, "并发编程", 0.42),
                        new com.interviewlab.api.contract.dto.WeakCategoryDTO(7L, "JVM", 0.55)))));
    }

    /** 开面 → {sessionId, interviewId, rounds, firstQuestion}。 */
    private JsonNode startInterview(long userId, int rounds) throws Exception {
        when(bankClient.questionsSample(anyString(), eq(null), anyInt(), anyInt()))
                .thenReturn(com.interviewlab.api.contract.dto.QuestionSampleResult.ok(List.of(
                        new com.interviewlab.api.contract.dto.QuestionSnapDTO(7L, "线程池核心参数",
                                2, "java", 3L, "并发编程", 1)), true));
        List<SseEvent> events = postSse(port, "/interview/start", user(userId),
                Map.of("positionCode", "java", "difficulty", 2, "rounds", rounds));
        // delta* → done
        assertThat(events).hasSize(3);
        assertThat(events.get(0).event()).isEqualTo("delta");
        SseEvent done = events.get(events.size() - 1);
        assertThat(done.event()).isEqualTo("done");
        return MAPPER.readTree(done.firstData());
    }

    @Test
    void interview_full_flow_should_reach_done_report_with_four_dimensions() throws Exception {
        JsonNode started = startInterview(1, 2);
        assertThat(started.get("rounds").asInt()).isEqualTo(2);
        assertThat(started.get("firstQuestion").asText()).isEqualTo("Hash" + "Map 底层是数组");
        long sessionId = started.get("sessionId").asLong();
        long interviewId = started.get("interviewId").asLong();

        // I2：面试配额已消耗 1
        Resp quota = get(rest, port, "/quota", user(1));
        assertThat(quota.data().get("interview").get("used").asLong()).isEqualTo(1);

        // I10 第 1 轮应答（REPLY 模式：点评+问题标记）
        STUB.mode = Mode.REPLY;
        List<SseEvent> reply1 = postSse(port, "/interview/" + sessionId + "/reply", user(1),
                Map.of("content", "corePoolSize 是常驻核心线程数……"));
        assertThat(reply1).hasSize(2);
        assertThat(reply1.get(0).event()).isEqualTo("delta");
        JsonNode done1 = MAPPER.readTree(reply1.get(1).firstData());
        assertThat(done1.get("round").asInt()).isEqualTo(1);
        assertThat(done1.get("finished").asBoolean()).isFalse();
        assertThat(done1.get("nextQuestion").asText()).isEqualTo("树化的触发条件？");

        // I10 第 2 轮（末轮：finished=true，无 nextQuestion）
        STUB.mode = Mode.STREAM;
        List<SseEvent> reply2 = postSse(port, "/interview/" + sessionId + "/reply", user(1),
                Map.of("content", "链表长度为 8 且数组长度 64 时树化"));
        JsonNode done2 = MAPPER.readTree(reply2.get(reply2.size() - 1).firstData());
        assertThat(done2.get("round").asInt()).isEqualTo(2);
        assertThat(done2.get("finished").asBoolean()).isTrue();
        assertThat(done2.has("nextQuestion") && !done2.get("nextQuestion").isNull()).isFalse();

        // 轮次答满后再 reply → A3101
        Resp extra = send(rest, port, "POST", "/interview/" + sessionId + "/reply", user(1),
                Map.of("content", "再来一轮"));
        assertThat(extra.status()).isEqualTo(404);
        assertThat(extra.codeText()).isEqualTo("A3101");

        // I11 finish → SCORING；评分异步（SCORE 模式输出模型评分 JSON）
        STUB.mode = Mode.SCORE;
        Resp finish = send(rest, port, "POST", "/interview/" + sessionId + "/finish", user(1), null);
        assertThat(finish.status()).isEqualTo(200);
        assertThat(finish.data().get("interviewId").asLong()).isEqualTo(interviewId);
        assertThat(finish.data().get("status").asText()).isEqualTo("SCORING");

        // I12 轮询至 DONE（J6 断言要点：四维分数渲染）
        Resp report = pollReport(sessionId, "DONE");
        assertThat(report.data().get("scores").get("dimensions")).hasSize(4);
        assertThat(report.data().get("scores").get("overall").asInt()).isEqualTo(80);
        assertThat(report.data().get("summary").asText()).contains("实践案例");
        assertThat(report.data().get("scores").get("dimensions").get(0).get("name").asText())
                .isEqualTo("知识深度");
    }

    @Test
    void interview_scoring_should_degrade_to_heuristic_when_upstream_down() throws Exception {
        JsonNode started = startInterview(1, 1);
        long sessionId = started.get("sessionId").asLong();

        STUB.mode = Mode.STREAM;
        postSse(port, "/interview/" + sessionId + "/reply", user(1), Map.of("content",
                "超过阈值翻倍；1.树化 2.红黑树，例如在链表长度 8 时，实际项目中见过"));

        // 上游评分失败（500）→ 本地启发式，报告仍可达 DONE
        STUB.mode = Mode.FAIL_500;
        Resp finish = send(rest, port, "POST", "/interview/" + sessionId + "/finish", user(1), null);
        assertThat(finish.data().get("status").asText()).isEqualTo("SCORING");

        Resp report = pollReport(sessionId, "DONE");
        assertThat(report.data().get("scores").get("dimensions")).hasSize(4);
        assertThat(report.data().get("summary").asText()).contains("上游不可用");
    }

    @Test
    void interview_report_should_stay_scoring_without_finish_and_reject_foreign_session()
            throws Exception {
        JsonNode started = startInterview(1, 2);
        long sessionId = started.get("sessionId").asLong();

        // 未 finish：报告 SCORING（无评分记录）
        Resp scoring = get(rest, port, "/interview/" + sessionId + "/report", user(1));
        assertThat(scoring.data().get("status").asText()).isEqualTo("SCORING");

        // 他人访问 → A3101（数据隔离）
        Resp foreign = get(rest, port, "/interview/" + sessionId + "/report", user(2));
        assertThat(foreign.status()).isEqualTo(404);
        assertThat(foreign.codeText()).isEqualTo("A3101");

        // 他人 reply → A3101
        Resp foreignReply = send(rest, port, "POST", "/interview/" + sessionId + "/reply",
                user(2), Map.of("content", "我来答"));
        assertThat(foreignReply.codeText()).isEqualTo("A3101");
    }

    @Test
    void interview_quota_should_be_exhausted_with_a5101_after_single_interview()
            throws Exception {
        // 管理端收紧面试配额为 1
        Resp updated = send(rest, port, "PUT", "/admin/quota/config",
                com.interviewlab.ai.it.AiITSupport.admin(), Map.of("interviewDailyLimit", 1));
        assertThat(updated.status()).isEqualTo(200);

        startInterview(1, 2);
        Resp second = send(rest, port, "POST", "/interview/start", user(1),
                Map.of("positionCode", "java"));
        assertThat(second.status()).isEqualTo(429);
        assertThat(second.codeText()).isEqualTo("A5101");
        assertThat(second.retryAfter()).isNotNull();
    }

    @Test
    void interview_start_should_validate_params_with_a1101() {
        Resp badDifficulty = send(rest, port, "POST", "/interview/start", user(1),
                Map.of("positionCode", "java", "difficulty", 9));
        assertThat(badDifficulty.status()).isEqualTo(400);
        assertThat(badDifficulty.codeText()).isEqualTo("A1101");

        Resp badRounds = send(rest, port, "POST", "/interview/start", user(1),
                Map.of("positionCode", "java", "rounds", 11));
        assertThat(badRounds.status()).isEqualTo(400);
        assertThat(badRounds.codeText()).isEqualTo("A1101");

        // 空白 positionCode：@NotBlank → G0101（通用参数码）；服务层 A1101 语义由 L1 覆盖
        Resp blankPosition = send(rest, port, "POST", "/interview/start", user(1),
                Map.of("positionCode", " "));
        assertThat(blankPosition.status()).isEqualTo(400);
        assertThat(blankPosition.codeText()).isEqualTo("G0101");
    }

    private Resp pollReport(long sessionId, String expectedStatus) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Resp report = null;
        while (System.nanoTime() < deadline) {
            report = get(rest, port, "/interview/" + sessionId + "/report", user(1));
            if (report.status() == 200 && expectedStatus.equals(
                    report.data().path("status").asText())) {
                return report;
            }
            TimeUnit.MILLISECONDS.sleep(200);
        }
        throw new AssertionError("报告未在 10s 内到达 " + expectedStatus + ": "
                + (report == null ? "null" : report.body()));
    }
}
