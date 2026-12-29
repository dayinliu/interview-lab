package com.interviewlab.learning.it;

import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.LearningServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 访问控制与隔离 IT（05 §2 权限矩阵服务端二次校验 + /internal 边界 + 用户隔离）：
 * learning 全部用户面=登录档——直连绕过网关无透传头 → 401 G0201；
 * /internal 仅服务间（InternalAccessFilter 拒外网转发特征头 403 O2101）；
 * 个人数据按 user_id 严格隔离。跨服务桩：HTTP 级 StubBankServer。
 */
@SpringBootTest(classes = LearningServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-learn-tables.sql")
class LearningAccessControlIT extends LearningITSupport {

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
    }

    @Test
    void user_endpoints_must_reject_anonymous_with_g0201() {
        // 匿名（无透传头）访问登录档接口 → 401 G0201（服务端二次校验）
        for (String path : new String[]{
                "/favorites?page=1&size=10", "/records?page=1&size=10", "/wrong?page=1&size=10",
                "/notes?page=1&size=10", "/review/today", "/dashboard", "/workbench",
                "/routes/1/progress", "/questions/201/state",
                "/questions?page=1&size=10&learnStatus=learned"}) {
            Resp resp = get(rest, port, path, anon());
            assertThat(resp.status()).as("匿名 %s 应 401", path).isEqualTo(401);
            assertThat(resp.codeText()).isEqualTo("G0201");
        }
        // 写接口同样拒绝
        Resp write = send(rest, port, "POST", "/favorites/201", anon(), null);
        assertThat(write.status()).isEqualTo(401);
        assertThat(write.codeText()).isEqualTo("G0201");
    }

    @Test
    void internal_endpoints_must_be_reachable_without_headers_and_reject_external_forward() {
        // 服务间直连（无透传头）可达
        Resp summary = get(rest, port, "/internal/learning/stats/summary", anon());
        assertThat(summary.status()).isEqualTo(200);

        // 携带外网转发特征头 → InternalAccessFilter 403 O2101（02 §6 纵深防御）
        HttpHeaders external = new HttpHeaders();
        external.set("X-Forwarded-For", "1.2.3.4");
        Resp blocked = get(rest, port, "/internal/learning/stats/summary", external);
        assertThat(blocked.status()).isEqualTo(403);
        assertThat(blocked.codeText()).isEqualTo("O2101");
    }

    @Test
    void personal_data_must_be_isolated_per_user() {
        // user(1) 收藏/笔记；user(2) 视角不可见（用户隔离）
        BANK.putSnap(new QuestionSnapDTO(501L, "隔离题", 2, "java", 11L, "集合", 1));
        assertThat(send(rest, port, "POST", "/favorites/501", user(1), null).status()).isEqualTo(200);
        assertThat(send(rest, port, "PUT", "/notes/501", user(1),
                Map.of("content", "我的笔记")).status()).isEqualTo(200);

        Resp myFavorites = get(rest, port, "/favorites?page=1&size=10", user(1));
        assertThat(myFavorites.data().get("total").asLong()).isEqualTo(1);
        Resp otherFavorites = get(rest, port, "/favorites?page=1&size=10", user(2));
        assertThat(otherFavorites.data().get("total").asLong()).isZero();
        Resp otherNotes = get(rest, port, "/notes?page=1&size=10", user(2));
        assertThat(otherNotes.data().get("total").asLong()).isZero();
        Resp otherState = get(rest, port, "/questions/501/state", user(2));
        assertThat(otherState.data().get("favorited").asBoolean()).isFalse();
        assertThat(otherState.data().get("hasNote").asBoolean()).isFalse();
    }
}
