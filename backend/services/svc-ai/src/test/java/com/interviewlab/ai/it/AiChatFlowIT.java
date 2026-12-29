package com.interviewlab.ai.it;

import com.interviewlab.ai.AiServiceApplication;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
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

import static com.interviewlab.ai.it.AiITSupport.SseEvent;
import static com.interviewlab.ai.it.AiITSupport.admin;
import static com.interviewlab.ai.it.AiITSupport.get;
import static com.interviewlab.ai.it.AiITSupport.postSse;
import static com.interviewlab.ai.it.AiITSupport.resetAiRedisKeys;
import static com.interviewlab.ai.it.AiITSupport.send;
import static com.interviewlab.ai.it.AiITSupport.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * T-AI2 问答全链路（J5 服务端等价，05 §3 事件契约真链路）：
 * I7 SSE delta*→done{sessionId,messageId,chatUsed} → 消息落库（I5）→ I2 配额读数；
 * 题目上下文注入（B31 快照桩）；I8 同步兜底；I6 幂等；A5101 配额耗尽（Retry-After）
 * 与 A5201 上游失败（同步 envelope / SSE error 事件）；I13 改配置即刻生效。
 */
@SpringBootTest(classes = AiServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-ai-tables.sql")
class AiChatFlowIT extends AiITSupport {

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
        registry.add("v2.ai.upstream.sentinel-resource", () -> "it-upstream-chat");
        registry.add("v2.ai.upstream.breaker-min-request-amount", () -> "1000");
        registry.add("v2.ai.upstream.rate-limit-per-min", () -> "10000");
    }

    @BeforeEach
    void setUp() {
        rest = buildClient();
        resetAiRedisKeys(redis);
        STUB.mode = StubUpstreamServer.Mode.STREAM;
    }

    @Test
    void chat_stream_should_emit_delta_then_done_and_persist_messages() throws Exception {
        List<SseEvent> events = postSse(port, "/chat/stream", user(1),
                Map.of("content", "HashMap 怎么扩容？"));

        // 05 §3 事件序列：delta* → done（桩每 delta 一个事件）
        assertThat(events).hasSize(3);
        assertThat(events.get(0).event()).isEqualTo("delta");
        assertThat(events.get(1).event()).isEqualTo("delta");
        SseEvent done = events.get(2);
        assertThat(done.event()).isEqualTo("done");
        assertThat(done.firstData()).contains("\"sessionId\":").contains("\"messageId\":")
                .contains("\"chatUsed\":1");

        // done 载荷字段解析
        var payload = MAPPER.readTree(done.firstData());
        long sessionId = payload.get("sessionId").asLong();
        long messageId = payload.get("messageId").asLong();

        // I5 消息落库：user + assistant（assistant 内容=delta 聚合）
        Resp messages = get(rest, port, "/sessions/" + sessionId + "/messages", user(1));
        assertThat(messages.status()).isEqualTo(200);
        assertThat(messages.data()).hasSize(2);
        assertThat(messages.data().get(0).get("role").asText()).isEqualTo("user");
        assertThat(messages.data().get(1).get("role").asText()).isEqualTo("assistant");
        assertThat(messages.data().get(1).get("content").asText()).isEqualTo("Hash" + "Map 底层是数组");
        assertThat(messages.data().get(1).get("id").asLong()).isEqualTo(messageId);
        assertThat(messages.data().get(1).get("createdAt").asText())
                .matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");

        // I2 配额读数（chat used=1）
        Resp quota = get(rest, port, "/quota", user(1));
        assertThat(quota.data().get("chat").get("used").asLong()).isEqualTo(1);
        assertThat(quota.data().get("chat").get("limit").asLong()).isEqualTo(20);
        assertThat(quota.data().get("interview").get("used").asLong()).isZero();

        // I3 会话列表：标题取内容片段
        Resp sessions = get(rest, port, "/sessions?page=1&size=10", user(1));
        assertThat(sessions.data().get("total").asLong()).isEqualTo(1);
        assertThat(sessions.data().get("list").get(0).get("title").asText()).isEqualTo("HashMap 怎么扩容？");
    }

    @Test
    void chat_stream_with_question_id_should_inject_context_and_link_session() throws Exception {
        when(bankClient.questionsBatch(anyString())).thenReturn(
                com.interviewlab.common.web.Result.ok(List.of(
                        new QuestionSnapDTO(7L, "HashMap 扩容机制", 2, "java", 3L, "集合", 1))));

        List<SseEvent> events = postSse(port, "/chat/stream", user(1),
                Map.of("questionId", 7, "content", "这个怎么理解"));
        SseEvent doneEvent = events.get(events.size() - 1);
        assertThat(doneEvent.event()).isEqualTo("done");

        long sessionId = MAPPER.readTree(doneEvent.firstData()).get("sessionId").asLong();
        Resp sessions = get(rest, port, "/sessions?page=1&size=10", user(1));
        assertThat(sessions.data().get("list").get(0).get("questionId").asLong()).isEqualTo(7);
        // 标题=首问内容片段（I7 免 sessionId 场景；questionId 已链接会话供溯源）
        assertThat(sessions.data().get("list").get(0).get("title").asText()).isEqualTo("这个怎么理解");
    }

    @Test
    void chat_stream_should_reject_offline_question_with_b3101() throws Exception {
        when(bankClient.questionsBatch(anyString())).thenReturn(
                com.interviewlab.common.web.Result.ok(List.of(
                        new QuestionSnapDTO(7L, "下架题", 2, "java", 3L, "集合", 0))));
        Resp resp = send(rest, port, "POST", "/chat", user(1),
                Map.of("questionId", 7, "content", "讲讲"));
        assertThat(resp.status()).isEqualTo(404);
        assertThat(resp.codeText()).isEqualTo("B3101");
    }

    @Test
    void chat_content_validation_should_return_a1101() throws Exception {
        // 空白内容：@NotBlank（Bean Validation）→ 400 G0101（03 §5.3 通用参数码）
        Resp blank = send(rest, port, "POST", "/chat", user(1), Map.of("content", "  "));
        assertThat(blank.status()).isEqualTo(400);
        assertThat(blank.codeText()).isEqualTo("G0101");

        Resp overlong = send(rest, port, "POST", "/chat", user(1),
                Map.of("content", "长".repeat(2001)));
        assertThat(overlong.status()).isEqualTo(400);
        assertThat(overlong.codeText()).isEqualTo("A1101");
    }

    @Test
    void chat_sync_should_return_content_and_chat_used() {
        Resp resp = send(rest, port, "POST", "/chat", user(1),
                Map.of("content", "同步问一下"));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data().get("content").asText()).isEqualTo("同步回答内容");
        assertThat(resp.data().get("chatUsed").asLong()).isEqualTo(1);
        assertThat(resp.data().get("sessionId").asLong()).isPositive();
    }

    @Test
    void chat_should_return_a5201_envelope_when_upstream_fails() {
        STUB.mode = StubUpstreamServer.Mode.FAIL_500;
        Resp resp = send(rest, port, "POST", "/chat", user(1), Map.of("content", "你好"));
        assertThat(resp.status()).isEqualTo(502);
        assertThat(resp.codeText()).isEqualTo("A5201");
    }

    @Test
    void chat_stream_should_send_error_event_when_upstream_fails_after_open() throws Exception {
        STUB.mode = StubUpstreamServer.Mode.FAIL_500;
        List<SseEvent> events = postSse(port, "/chat/stream", user(1), Map.of("content", "你好"));
        assertThat(events).hasSize(1);
        assertThat(events.get(0).event()).isEqualTo("error");
        assertThat(events.get(0).firstData()).contains("A5201");
    }

    @Test
    void quota_should_be_exhausted_with_a5101_and_retry_after_after_admin_updates_limit() {
        // I13 收紧到 1 次/日
        Resp updated = send(rest, port, "PUT", "/admin/quota/config", admin(),
                Map.of("chatDailyLimit", 1));
        assertThat(updated.status()).isEqualTo(200);

        Resp first = send(rest, port, "POST", "/chat", user(1), Map.of("content", "第一次"));
        assertThat(first.status()).isEqualTo(200);

        Resp second = send(rest, port, "POST", "/chat", user(1), Map.of("content", "第二次"));
        assertThat(second.status()).isEqualTo(429);
        assertThat(second.codeText()).isEqualTo("A5101");
        // Retry-After = 至次日 0 点秒数（03 §3.4）
        assertThat(second.retryAfter()).isNotNull();
        assertThat(Long.parseLong(second.retryAfter())).isBetween(1L, 86401L);

        // 配额按用户隔离：用户 2 不受影响
        Resp other = send(rest, port, "POST", "/chat", user(2), Map.of("content", "别人还没用"));
        assertThat(other.status()).isEqualTo(200);
    }

    @Test
    void quota_config_change_should_not_affect_already_recorded_usage_reading() {
        send(rest, port, "POST", "/chat", user(1), Map.of("content", "先聊一次"));
        Resp before = get(rest, port, "/quota", user(1));
        assertThat(before.data().get("chat").get("used").asLong()).isEqualTo(1);

        send(rest, port, "PUT", "/admin/quota/config", admin(), Map.of("chatDailyLimit", 5));
        // 快照语义：已用计数不回退
        Resp after = get(rest, port, "/quota", user(1));
        assertThat(after.data().get("chat").get("used").asLong()).isEqualTo(1);
        assertThat(after.data().get("chat").get("limit").asLong()).isEqualTo(5);
    }

    @Test
    void ai_quota_config_update_should_report_audit_via_o7_stub() {
        Mockito.reset(auditClient);
        when(auditClient.audit(org.mockito.ArgumentMatchers.any())).thenReturn(
                com.interviewlab.common.web.Result.ok());
        send(rest, port, "PUT", "/admin/quota/config", admin(), Map.of("chatDailyLimit", 9));
        // O7 异步归口（02 §6）：最终到达 svc-admin（此处为桩）
        org.mockito.Mockito.verify(auditClient,
                org.mockito.Mockito.timeout(3000)).audit(
                org.mockito.ArgumentMatchers.argThat(entry ->
                        entry.service().equals("svc-ai")
                                && entry.action().equals("QUOTA_CONFIG_UPDATE")
                                && entry.detail().contains("9")));
    }
}
