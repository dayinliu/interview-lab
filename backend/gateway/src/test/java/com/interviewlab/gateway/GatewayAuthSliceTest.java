package com.interviewlab.gateway;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.security.JwtTokenUtil;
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

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Gateway WebFlux 切片测试（WebTestClient → 真实 Netty + 路由链 → 回显桩下游）：
 * StripPrefix=2 转发、B2101 游客详情拦截、G0201 认证、O2101 角色门禁、
 * /internal 不可达、伪造透传头清除、X-Request-Id 常驻。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayAuthSliceTest {

    static final EchoDownstreamServer STUB = new EchoDownstreamServer();
    static final int STUB_PORT = STUB.start();

    static final String SECRET = "unit-test-secret-0123456789abcdef-UNIT-TEST-ONLY";
    static final JwtTokenUtil JWT = new JwtTokenUtil(SECRET);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    WebTestClient client;

    /** 网关实际监听端口（rev-sec R1：原始 socket 直发请求行用，绕过测试客户端 URI 归一化）。 */
    @LocalServerPort
    int serverPort;

    @MockBean
    com.interviewlab.gateway.security.TokenBlacklistChecker blacklistChecker;

    @DynamicPropertySource
    static void gatewayRoutes(DynamicPropertyRegistry registry) {
        route(registry, 0, "t-user-admin", "/api/user/admin/**", true);
        route(registry, 1, "t-user", "/api/user/**", false);
        route(registry, 2, "t-bank-admin", "/api/bank/admin/**", true);
        route(registry, 3, "t-bank", "/api/bank/**", false);
        route(registry, 4, "t-learning", "/api/learning/**", false);
        route(registry, 5, "t-exam", "/api/exam/**", false);
        route(registry, 6, "t-ai", "/api/ai/**", false);
        route(registry, 7, "t-admin", "/api/admin/**", true);
    }

    private static void route(DynamicPropertyRegistry registry, int index, String id, String path, boolean adminOnly) {
        String p = "spring.cloud.gateway.routes[" + index + "]";
        registry.add(p + ".id", () -> id);
        registry.add(p + ".uri", () -> "http://127.0.0.1:" + STUB_PORT);
        registry.add(p + ".predicates[0]", () -> "Path=" + path);
        registry.add(p + ".filters[0]", () -> "StripPrefix=2");
        if (adminOnly) {
            registry.add(p + ".filters[1]", () -> "RoleCheck");
        }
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
        return JWT.generateAccessToken(1001L, "alice", "USER", "jti-alice");
    }

    private String adminToken() {
        return JWT.generateAccessToken(1L, "root", "ADMIN", "jti-root");
    }

    /** 请求并解析回显桩 JSON（下游看到的一切）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> forwardAndGetEcho(String path, String token, String... forgedHeaders) {
        var spec = client.get().uri(path);
        if (token != null) {
            spec.header("Authorization", "Bearer " + token);
        }
        for (int i = 0; i < forgedHeaders.length; i += 2) {
            spec.header(forgedHeaders[i], forgedHeaders[i + 1]);
        }
        byte[] body = spec.exchange()
                .expectStatus().isOk()
                .expectBody()
                .returnResult().getResponseBody();
        return parseEcho(body);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseEcho(byte[] body) {
        try {
            return MAPPER.readValue(body, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("回显桩响应解析失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> echoHeaders(Map<String, Object> echo) {
        return (Map<String, Object>) echo.get("headers");
    }

    // ==================== 路由与 StripPrefix ====================

    @Test
    void should_forward_with_stripped_prefix_to_downstream() {
        Map<String, Object> echo = forwardAndGetEcho("/api/bank/positions", null);
        assertThat(echo.get("path")).as("StripPrefix=2 剥掉 /api/bank").isEqualTo("/positions");
        assertThat(echo.get("method")).isEqualTo("GET");
    }

    @Test
    void should_forward_query_params_untouched() {
        Map<String, Object> echo = forwardAndGetEcho("/api/bank/categories?position=java", null);
        assertThat(echo.get("path")).isEqualTo("/categories");
        assertThat(echo.get("query")).isEqualTo("position=java");
    }

    // ==================== 匿名白名单（05 §2 访问控制矩阵） ====================

    @Test
    void should_allow_anonymous_bank_browse_paths() {
        String[] anon = {
                "/api/bank/positions", "/api/bank/categories", "/api/bank/knowledge/tree",
                "/api/bank/questions", "/api/bank/search",
                "/api/bank/routes", "/api/bank/routes/backend-road",
                "/api/bank/collections", "/api/bank/collections/hot-100",
                "/api/bank/v3/api-docs"
        };
        for (String path : anon) {
            client.get().uri(path).exchange().expectStatus().isOk();
        }
    }

    @Test
    void should_allow_anonymous_auth_and_wechat_paths() {
        String[] anonPost = {
                "/api/user/auth/register", "/api/user/auth/login", "/api/user/auth/refresh",
                "/api/user/auth/wechat/qrcode", "/api/user/auth/wechat/mock/confirm"
        };
        for (String path : anonPost) {
            client.post().uri(path).exchange().expectStatus().isOk();
        }
        String[] anonGet = {"/api/user/auth/wechat/config", "/api/user/auth/wechat/status"};
        for (String path : anonGet) {
            client.get().uri(path).exchange().expectStatus().isOk();
        }
    }

    /** 游客白嫖防线：题目详情必须登录，返回 403 B2101（引导登录），绝不透传下游。 */
    @Test
    void should_block_anonymous_question_detail_with_403_b2101() {
        long before = STUB.requestCount();
        client.get().uri("/api/bank/questions/123").exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath("$.code").isEqualTo("B2101")
                .jsonPath("$.message").isEqualTo("请先登录后查看题目详情");
        assertThat(STUB.requestCount()).as("B2101 拦截在网关，下游不得收到请求").isEqualTo(before);
    }

    @Test
    void should_require_login_for_random_pick_instead_of_b2101() {
        client.get().uri("/api/bank/questions/random").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("G0201");
    }

    @Test
    void should_allow_question_detail_with_valid_token() {
        Map<String, Object> echo = forwardAndGetEcho("/api/bank/questions/123", userToken());
        assertThat(echo.get("path")).isEqualTo("/questions/123");
    }

    // ==================== JWT 校验 → 401 G0201 ====================

    @Test
    void should_return_401_g0201_when_token_missing_on_protected_path() {
        client.get().uri("/api/learning/dashboard").exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo("G0201");
    }

    @Test
    void should_return_401_g0201_when_token_expired() {
        String expired = JWT.generateTokenWithTtl(1001L, "jti-exp", "access", -60);
        client.get().uri("/api/learning/dashboard")
                .header("Authorization", "Bearer " + expired)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("G0201");
    }

    @Test
    void should_return_401_g0201_when_token_signed_by_unknown_key() {
        JwtTokenUtil attacker = new JwtTokenUtil("attacker-secret-0123456789abcdef-XXYYZZQQ");
        String forged = attacker.generateAccessToken(1001L, "alice", "USER", "jti-x");
        client.get().uri("/api/learning/dashboard")
                .header("Authorization", "Bearer " + forged)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("G0201");
    }

    @Test
    void should_return_401_g0201_when_refresh_token_used_as_access() {
        String refresh = JWT.generateRefreshToken(1001L, "jti-r");
        client.get().uri("/api/learning/dashboard")
                .header("Authorization", "Bearer " + refresh)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("G0201");
    }

    @Test
    void should_return_401_g0201_when_token_is_blacklisted() {
        given(blacklistChecker.isBlacklisted("jti-logout")).willReturn(Mono.just(true));
        String token = JWT.generateAccessToken(1001L, "alice", "USER", "jti-logout");
        client.get().uri("/api/learning/dashboard")
                .header("Authorization", "Bearer " + token)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("G0201");
    }

    // ==================== 透传头：清除伪造 + 写入真实 ====================

    @Test
    void should_write_real_user_headers_from_parsed_token() {
        Map<String, Object> headers = echoHeaders(forwardAndGetEcho("/api/learning/dashboard", userToken()));
        assertThat(headers.get("x-user-id")).isEqualTo("1001");
        assertThat(headers.get("x-user-name")).isEqualTo("alice");
        assertThat(headers.get("x-user-role")).isEqualTo("USER");
    }

    @Test
    void should_overwrite_forged_headers_with_real_values() {
        Map<String, Object> headers = echoHeaders(forwardAndGetEcho("/api/learning/dashboard",
                userToken(), "X-User-Id", "999", "X-User-Role", "ADMIN", "X-User-Name", "hacker"));
        assertThat(headers.get("x-user-id")).as("伪造 X-User-Id 必须被真实值覆盖").isEqualTo("1001");
        assertThat(headers.get("x-user-role")).as("伪造 ADMIN 必须被真实 USER 覆盖").isEqualTo("USER");
        assertThat(headers.get("x-user-name")).isEqualTo("alice");
    }

    @Test
    void should_strip_forged_headers_on_anonymous_whitelist_requests() {
        Map<String, Object> headers = echoHeaders(forwardAndGetEcho("/api/bank/positions",
                null, "X-User-Id", "999", "X-User-Role", "ADMIN"));
        assertThat(headers.get("x-user-id")).as("匿名请求伪造头必须被剥除").isEqualTo("");
        assertThat(headers.get("x-user-role")).isEqualTo("");
    }

    // ==================== 角色门禁 → 403 O2101 ====================

    @Test
    void should_reject_user_token_on_admin_dashboard_with_o2101() {
        client.get().uri("/api/admin/dashboard/overview")
                .header("Authorization", "Bearer " + userToken())
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("O2101");
    }

    @Test
    void should_reject_user_token_on_bank_admin_route_with_o2101() {
        client.get().uri("/api/bank/admin/questions")
                .header("Authorization", "Bearer " + userToken())
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("O2101");
    }

    @Test
    void should_allow_admin_token_on_admin_paths_with_real_role_header() {
        Map<String, Object> headers = echoHeaders(forwardAndGetEcho("/api/bank/admin/questions", adminToken()));
        assertThat(headers.get("x-user-role")).isEqualTo("ADMIN");
        assertThat(headers.get("x-user-id")).isEqualTo("1");

        Map<String, Object> adminEcho = forwardAndGetEcho("/api/admin/dashboard/overview", adminToken());
        assertThat(adminEcho.get("path")).isEqualTo("/dashboard/overview");
        assertThat(echoHeaders(adminEcho).get("x-user-role")).isEqualTo("ADMIN");
    }

    // ==================== /internal 永不路由 ====================

    @Test
    void should_never_route_internal_paths_through_gateway() {
        long before = STUB.requestCount();
        client.get().uri("/internal/user/stats/summary").exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("G5301");
        assertThat(STUB.requestCount()).as("/internal 绝不透传下游").isEqualTo(before);
    }

    /** rev-sec R1 Blocking #2：/api/{svc}/internal/** 同样永不路由（防借业务前缀借道 internal）。 */
    @Test
    void should_never_route_api_svc_internal_paths_through_gateway() {
        long before = STUB.requestCount();
        client.get().uri("/api/user/internal/user/stats/summary").exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("G5301");
        assertThat(STUB.requestCount()).as("/api/{svc}/internal 绝不透传下游").isEqualTo(before);
    }

    /** rev-sec R1 Blocking #2：透传前剥离客户端伪造标记并统一注入 X-Gateway-External: 1。 */
    @Test
    void should_overwrite_forged_gateway_external_marker_on_forward() {
        Map<String, Object> headers = echoHeaders(forwardAndGetEcho("/api/bank/positions",
                null, "X-Gateway-External", "0"));
        assertThat(headers.get("x-gateway-external"))
                .as("客户端伪造的 X-Gateway-External 必须被网关统一覆盖为 1")
                .isEqualTo("1");
    }

    // ==================== 入站 XFF 净化（rev-sec R1 F1） ====================

    /** 客户端伪造 X-Forwarded-For 首跳必须在网关被剥离，下游读到网关重写的真实 remoteAddr。 */
    @Test
    void should_strip_forged_xff_and_rewrite_with_real_remote_addr() {
        Map<String, Object> headers = echoHeaders(forwardAndGetEcho("/api/bank/positions",
                null, "X-Forwarded-For", "6.6.6.6, 7.7.7.7"));
        Object xff = headers.get("x-forwarded-for");
        assertThat(String.valueOf(xff))
                .as("伪造 XFF（6.6.6.6/7.7.7.7）不得透传下游")
                .doesNotContain("6.6.6.6")
                .doesNotContain("7.7.7.7");
        assertThat(String.valueOf(xff))
                .as("剥离后由 SCG 以真实 remoteAddr 重写为唯一一跳")
                .isEqualTo("127.0.0.1");
    }

    /** 无伪造 XFF 的普通请求同样获得网关重写的单跳真实 IP（净化为无条件重写）。 */
    @Test
    void should_rewrite_xff_from_real_remote_addr_on_plain_request() {
        Map<String, Object> headers = echoHeaders(forwardAndGetEcho("/api/bank/positions", null));
        assertThat(headers.get("x-forwarded-for")).isEqualTo("127.0.0.1");
    }

    // ==================== 路径规范化护栏（rev-sec R1 Blocking #1） ====================

    /**
     * 原始 socket 直发请求行（rev-sec R1）：WebTestClient/reactor-netty 客户端管线会把
     * {@code //}、{@code ;}、{@code \} 归一化洗掉，测不出真实攻击 wire；攻击者实际是
     * 裸 HTTP 请求行直发，故此处绕过测试客户端，逐字节还原攻击请求。
     *
     * @return 完整 HTTP 响应（状态行 + 头 + body）
     */
    private String rawGet(String rawRequestLine) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", serverPort)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write((rawRequestLine + "\r\n"
                    + "Host: 127.0.0.1\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            byte[] all = socket.getInputStream().readAllBytes();
            assertThat(all.length).as("网关必须响应非空内容").isPositive();
            return new String(all, StandardCharsets.UTF_8);
        }
    }

    @Test
    void should_reject_double_slash_admin_bypass_with_400_g0101() throws IOException {
        long before = STUB.requestCount();
        String response = rawGet("GET /api/bank//admin/questions HTTP/1.1");
        assertThat(response).as("双斜杠绕过必须在网关 400 G0101 拦截")
                .startsWith("HTTP/1.1 400")
                .contains("G0101");
        assertThat(STUB.requestCount()).as("// 绕过路径绝不触达下游").isEqualTo(before);
    }

    @Test
    void should_reject_dot_segment_admin_bypass_with_400_g0101() {
        for (String path : java.util.List.of(
                "/api/bank/./admin/questions", "/api/bank/x/../admin/questions")) {
            long before = STUB.requestCount();
            client.get().uri(path).exchange()
                    .expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.code").isEqualTo("G0101");
            assertThat(STUB.requestCount()).as(path + " 点段绕过绝不触达下游").isEqualTo(before);
        }
    }

    /** %61dmin 解码后即 admin——必须按 raw 路径拦截，绝不给 Path 断言/角色门禁解码绕过机会。 */
    @Test
    void should_reject_percent_encoded_admin_bypass_with_400_g0101() {
        long before = STUB.requestCount();
        client.get().uri("/api/bank/%61dmin/questions").exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("G0101")
                .jsonPath("$.traceId").exists();
        assertThat(STUB.requestCount()).as("% 编码绕过绝不触达下游").isEqualTo(before);
    }

    /** 分号（matrix 参数）与反斜杠（分隔符歧义）同样走原始 wire 校验。 */
    @Test
    void should_reject_semicolon_and_backslash_paths_with_400_g0101() throws IOException {
        long before = STUB.requestCount();
        String semicolon = rawGet("GET /api/bank/questions/123;jsessionid=x HTTP/1.1");
        assertThat(semicolon).as("分号路径必须 400 G0101 拦截")
                .startsWith("HTTP/1.1 400")
                .contains("G0101");

        String backslash = rawGet("GET /api/bank\\admin\\questions HTTP/1.1");
        // 反斜杠被 reactor-netty HTTP 编解码层（早于应用过滤器）直接 400 + 空响应关闭，
        // 比应用层 G0101 信封更前置——两层拦截语义一致：网关即拒，绝不透传下游
        assertThat(backslash).as("反斜杠路径必须在网关（编解码层或应用层）400 拦截")
                .startsWith("HTTP/1.1 400");

        assertThat(STUB.requestCount()).as("危险字符路径绝不触达下游").isEqualTo(before);
    }

    /** 尾斜杠兼容：/api/bank/questions/{id}/ 与无尾斜杠同语义（匿名仍 403 B2101）。 */
    @Test
    void should_block_trailing_slash_question_detail_anonymously_with_b2101() {
        long before = STUB.requestCount();
        client.get().uri("/api/bank/questions/123/").exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("B2101");
        assertThat(STUB.requestCount()).as("尾斜杠变体绝不透传下游").isEqualTo(before);
    }

    // ==================== 必填 claim 校验（rev-sec R1） ====================

    /** 缺 role claim 的 Token（uid 有值）：一律 401 G0201，不得采信。 */
    @Test
    void should_return_401_g0201_when_token_lacks_role_claim() {
        String noRole = JWT.generateTokenWithTtl(1001L, "jti-norole", "access", 60);
        client.get().uri("/api/learning/dashboard")
                .header("Authorization", "Bearer " + noRole)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("G0201");
    }

    // ==================== X-Request-Id 常驻 ====================

    @Test
    void should_return_32_hex_request_id_on_every_response() {
        byte[] body = client.get().uri("/api/bank/positions").exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Request-Id")
                .expectBody().returnResult().getResponseBody();
        // 响应头已断言存在；此处再断言下游收到的 X-Request-Id 与响应一致
        Map<String, Object> echo = parseEcho(body);
        assertThat(echoHeaders(echo).get("x-request-id")).asString().matches("[0-9a-f]{32}");
    }

    @Test
    void should_pass_through_valid_incoming_request_id() {
        String incoming = "fedcba9876543210fedcba9876543210";
        byte[] body = client.get().uri("/api/bank/positions")
                .header("X-Request-Id", incoming)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Request-Id", incoming)
                .expectBody().returnResult().getResponseBody();
        Map<String, Object> echo = parseEcho(body);
        assertThat(echoHeaders(echo).get("x-request-id")).isEqualTo(incoming);
    }

    // ==================== 未匹配路由 ====================

    @Test
    void should_wrap_unmatched_route_404_as_result_json() {
        client.get().uri("/api/unknown-svc/anything").exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.code").isEqualTo("G5301")
                .jsonPath("$.message").isEqualTo("服务繁忙，请稍后重试")
                .jsonPath("$.traceId").exists();
    }
}
