package com.interviewlab.gateway;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.security.JwtTokenUtil;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * M0-2 探针路径网关门禁（AC7，docs/08 §3）：/api/exam/_trace/probe 走既有
 * /api/exam/** 路由与 JWT 校验——<b>严禁放宽白名单</b>：
 * 未认证 → 401 G0201；认证后正常转发（StripPrefix=2 → /_trace/probe）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayProbeTraceGuardTest {

    static final EchoDownstreamServer STUB = new EchoDownstreamServer();
    static final int STUB_PORT = STUB.start();

    static final String SECRET = "unit-test-secret-0123456789abcdef-UNIT-TEST-ONLY";
    static final JwtTokenUtil JWT = new JwtTokenUtil(SECRET);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    WebTestClient client;

    @LocalServerPort
    int serverPort;

    @MockBean
    com.interviewlab.gateway.security.TokenBlacklistChecker blacklistChecker;

    @DynamicPropertySource
    static void gatewayRoutes(DynamicPropertyRegistry registry) {
        String p = "spring.cloud.gateway.routes[0]";
        registry.add(p + ".id", () -> "t-exam");
        registry.add(p + ".uri", () -> "http://127.0.0.1:" + STUB_PORT);
        registry.add(p + ".predicates[0]", () -> "Path=/api/exam/**");
        registry.add(p + ".filters[0]", () -> "StripPrefix=2");
    }

    @AfterAll
    static void stopStub() {
        STUB.stop();
    }

    @BeforeEach
    void stubBlacklistAllowAll() {
        given(blacklistChecker.isBlacklisted(any())).willReturn(Mono.just(false));
    }

    private String userToken() {
        return JWT.generateAccessToken(1001L, "alice", "USER", "jti-alice-probe");
    }

    /** AC7 负例：探针路径未认证 → 401 G0201，绝不转发下游。 */
    @Test
    void probe_path_without_token_is_rejected_401() {
        long before = STUB.requestCount();
        client.get().uri("/api/exam/_trace/probe")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo(ErrorCode.G0201.getCode());
        assertThat(STUB.requestCount()).as("拒绝请求绝不触达下游").isEqualTo(before);
    }

    /** 伪造 JWT → 401；非 GET 方法同样受保护（探针为 GET，POST 无白名单）。 */
    @Test
    void probe_path_with_forged_token_is_rejected_401() {
        client.get().uri("/api/exam/_trace/probe")
                .header("Authorization", "Bearer not-a-jwt")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo(ErrorCode.G0201.getCode());
    }

    /** 认证后：既有路由转发（StripPrefix=2），X-Request-Id 透传，白名单零改动。 */
    @Test
    void probe_path_with_valid_token_is_forwarded_with_request_id() throws Exception {
        String body = client.get().uri("/api/exam/_trace/probe?scenario=normal")
                .header("Authorization", "Bearer " + userToken())
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Request-Id")
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        Map<String, Object> echo = MAPPER.readValue(body, new TypeReference<>() { });
        assertThat(echo.get("path")).isEqualTo("/_trace/probe");
        assertThat(echo.get("query")).isEqualTo("scenario=normal");
        @SuppressWarnings("unchecked")
        Map<String, Object> headers = (Map<String, Object>) echo.get("headers");
        assertThat((String) headers.get("x-request-id")).matches("[0-9a-f]{32}");
    }
}
