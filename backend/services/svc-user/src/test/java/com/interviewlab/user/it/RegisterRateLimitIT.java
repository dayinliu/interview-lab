package com.interviewlab.user.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.user.UserServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A1 注册限流 L2（rev-arch R1 F-ARCH-02a/02b）：
 * 阈值压到 2/分钟（@TestPropertySource 覆盖），第 3 次 → 429 U5101，
 * 并断言 Retry-After 响应头（x51x 统一追加，网关 Sentinel 同语义）。
 */
@SpringBootTest(classes = UserServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@TestPropertySource(properties = {
        "v2.user.rate-limit.enabled=true",
        "v2.user.rate-limit.register-per-minute=2"
})
@Sql("classpath:sql/truncate-user-tables.sql")
class RegisterRateLimitIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    private RestTemplate rest;

    /** 响应（语义化 HTTP 状态 + envelope + Retry-After 头）。 */
    private record Resp(int status, JsonNode body, String retryAfter) {
        String codeText() {
            return body.path("code").asText();
        }
    }

    @BeforeEach
    void setUpClientAndCleanRateLimitKeys() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newHttpClient());
        rest = new RestTemplate(factory);
        rest.setErrorHandler(new org.springframework.web.client.ResponseErrorHandler() {
            @Override
            public boolean hasError(org.springframework.http.client.ClientHttpResponse response) {
                return false;
            }

            @Override
            public void handleError(org.springframework.http.client.ClientHttpResponse response) {
                // no-op：由断言核验语义化状态码
            }
        });
        // 限流计数窗口清零，用例间互不污染（计数含 ratelimit 键空间）
        Set<String> keys = redis.keys("v2:user:auth:ratelimit:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    @Test
    void a1_register_over_limit_should_return_429_u5101_with_retry_after_header() throws Exception {
        String base = unique("rl");
        // 阈值 2：前两次放行
        Resp first = postRegister(base + "a");
        assertThat(first.status()).isEqualTo(200);
        Resp second = postRegister(base + "b");
        assertThat(second.status()).isEqualTo(200);

        // 第 3 次（IP 维度超限，与用户名无关）→ 429 U5101
        Resp third = postRegister(base + "c");
        assertThat(third.status()).isEqualTo(429);
        assertThat(third.codeText()).isEqualTo("U5101");
        assertThat(third.body().path("message").asText()).isEqualTo("操作过于频繁");

        // Retry-After 头（x51x 统一追加，rev-arch R1 F-ARCH-02b；未显式携带按默认 60）
        assertThat(third.retryAfter()).as("429 必须携带 Retry-After 头").isEqualTo("60");
    }

    @Test
    void a1_register_over_limit_should_refuse_even_within_username_quota() throws Exception {
        // username 维度各异（每个名字都是首次），IP 维度超限 → 仍拦截（IP 维度独立生效）
        Resp first = postRegister(unique("rla"));
        assertThat(first.status()).isEqualTo(200);
        Resp second = postRegister(unique("rlb"));
        assertThat(second.status()).isEqualTo(200);
        Resp third = postRegister(unique("rlc"));
        assertThat(third.status()).isEqualTo(429);
        assertThat(third.codeText()).isEqualTo("U5101");
        assertThat(third.retryAfter()).isEqualTo("60");
    }

    private Resp postRegister(String username) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange(
                "http://localhost:" + port + "/auth/register", HttpMethod.POST,
                new HttpEntity<>(MAPPER.writeValueAsString(Map.of("username", username, "password", "passw0rd1")),
                        headers),
                String.class);
        JsonNode body = MAPPER.readTree(response.getBody());
        return new Resp(response.getStatusCode().value(), body,
                response.getHeaders().getFirst("Retry-After"));
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }
}
