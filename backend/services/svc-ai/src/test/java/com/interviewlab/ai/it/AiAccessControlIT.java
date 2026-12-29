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
import static com.interviewlab.ai.it.AiITSupport.anon;
import static com.interviewlab.ai.it.AiITSupport.get;
import static com.interviewlab.ai.it.AiITSupport.resetAiRedisKeys;
import static com.interviewlab.ai.it.AiITSupport.send;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-AI1 访问控制矩阵（05 §2：全部 ai 用户面登录；/admin 二次校验 O2101；
 * 参数校验 A1101；会话归属隔离 A3101 数据隔离语义）。
 */
@SpringBootTest(classes = AiServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-ai-tables.sql")
class AiAccessControlIT extends AiITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    private RestTemplate rest;

    /** Feign 桩化（06 §3：跨服务交互必须桩化；业务路径不触上游内部接口）。 */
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
        registry.add("v2.ai.upstream.sentinel-resource", () -> "it-upstream-access");
        // 主上下文熔断参数放大（minRequestAmount=1000）：行为断言不误触发熔断
        registry.add("v2.ai.upstream.breaker-min-request-amount", () -> "1000");
        registry.add("v2.ai.upstream.rate-limit-per-min", () -> "10000");
    }

    @BeforeEach
    void setUp() {
        rest = buildClient();
        resetAiRedisKeys(redis);
    }

    @Test
    void anonymous_should_be_rejected_with_g0201_on_user_endpoints() {
        Resp model = get(rest, port, "/model", anon());
        assertThat(model.status()).isEqualTo(401);
        assertThat(model.codeText()).isEqualTo("G0201");

        Resp quota = get(rest, port, "/quota", anon());
        assertThat(quota.status()).isEqualTo(401);
        assertThat(quota.codeText()).isEqualTo("G0201");

        Resp sessions = get(rest, port, "/sessions?page=1&size=10", anon());
        assertThat(sessions.status()).isEqualTo(401);
        assertThat(sessions.codeText()).isEqualTo("G0201");
    }

    @Test
    void user_role_should_be_rejected_on_admin_quota_config_with_o2101() {
        Resp forbidden = get(rest, port, "/admin/quota/config", user(1));
        assertThat(forbidden.status()).isEqualTo(403);
        assertThat(forbidden.codeText()).isEqualTo("O2101");

        Resp writeForbidden = send(rest, port, "PUT", "/admin/quota/config", user(1),
                java.util.Map.of("chatDailyLimit", 5));
        assertThat(writeForbidden.status()).isEqualTo(403);
        assertThat(writeForbidden.codeText()).isEqualTo("O2101");
    }

    @Test
    void admin_should_read_and_update_quota_config() {
        Resp read = get(rest, port, "/admin/quota/config", admin());
        assertThat(read.status()).isEqualTo(200);
        assertThat(read.data().get("chatDailyLimit").asInt()).isEqualTo(20);
        assertThat(read.data().get("interviewDailyLimit").asInt()).isEqualTo(3);

        Resp updated = send(rest, port, "PUT", "/admin/quota/config", admin(),
                java.util.Map.of("chatDailyLimit", 30));
        assertThat(updated.status()).isEqualTo(200);
        assertThat(updated.data().get("chatDailyLimit").asInt()).isEqualTo(30);
        assertThat(updated.data().get("interviewDailyLimit").asInt()).isEqualTo(3);

        // 部分更新（仅 interview）
        Resp partial = send(rest, port, "PUT", "/admin/quota/config", admin(),
                java.util.Map.of("interviewDailyLimit", 4));
        assertThat(partial.status()).isEqualTo(200);
        assertThat(partial.data().get("chatDailyLimit").asInt()).isEqualTo(30);
        assertThat(partial.data().get("interviewDailyLimit").asInt()).isEqualTo(4);

        // 空体 → G0101
        Resp invalid = send(rest, port, "PUT", "/admin/quota/config", admin(),
                java.util.Map.of());
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.codeText()).isEqualTo("G0101");
    }

    @Test
    void session_isolation_should_return_a3101_for_foreign_session() {
        // 用户 2 建会话 → 用户 1 读/删 → A3101；用户 2 自身幂等删除 200
        Resp created = send(rest, port, "POST", "/sessions", user(2),
                java.util.Map.of("type", "CHAT"));
        assertThat(created.status()).isEqualTo(200);
        long sessionId = created.data().get("sessionId").asLong();

        Resp foreignRead = get(rest, port, "/sessions/" + sessionId + "/messages", user(1));
        assertThat(foreignRead.status()).isEqualTo(404);
        assertThat(foreignRead.codeText()).isEqualTo("A3101");

        Resp foreignDelete = send(rest, port, "DELETE", "/sessions/" + sessionId, user(1), null);
        assertThat(foreignDelete.status()).isEqualTo(404);
        assertThat(foreignDelete.codeText()).isEqualTo("A3101");

        Resp ownList = get(rest, port, "/sessions?page=1&size=10", user(2));
        assertThat(ownList.status()).isEqualTo(200);
        assertThat(ownList.data().get("total").asLong()).isEqualTo(1);

        Resp ownDelete = send(rest, port, "DELETE", "/sessions/" + sessionId, user(2), null);
        assertThat(ownDelete.status()).isEqualTo(200);
        // 幂等：再删仍 200；列表消失
        assertThat(send(rest, port, "DELETE", "/sessions/" + sessionId, user(2), null)
                .status()).isEqualTo(200);
        Resp afterDelete = get(rest, port, "/sessions?page=1&size=10", user(2));
        assertThat(afterDelete.data().get("total").asLong()).isZero();
        // 不存在的会话消息 → A3101
        Resp missing = get(rest, port, "/sessions/" + sessionId + "/messages", user(2));
        assertThat(missing.codeText()).isEqualTo("A3101");
    }

    @Test
    void session_type_validation_should_return_g0101() {
        Resp invalid = send(rest, port, "POST", "/sessions", user(1),
                java.util.Map.of("type", "FOO"));
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.codeText()).isEqualTo("G0101");

        Resp interviewNoPosition = send(rest, port, "POST", "/sessions", user(1),
                java.util.Map.of("type", "INTERVIEW"));
        assertThat(interviewNoPosition.status()).isEqualTo(400);
        assertThat(interviewNoPosition.codeText()).isEqualTo("A1101");

        Resp typeFilter = get(rest, port, "/sessions?page=1&size=10&type=FOO", user(1));
        assertThat(typeFilter.status()).isEqualTo(400);
        assertThat(typeFilter.codeText()).isEqualTo("G0101");
    }
}
