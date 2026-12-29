package com.interviewlab.user.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.user.UserServiceApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 合成老账号登录 2.0 实测（任务 AC3 后半段）：迁移后 BCrypt 密文原样可用——
 * Spring 上下文指向迁移产物库（v2t_user_migdst），A2 账密登录全链路签发双 Token。
 * 注意：不挂 @Sql 清表——数据来自迁移脚本，清表会破坏被测数据。
 */
@SpringBootTest(classes = UserServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MigratedLoginIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @LocalServerPort
    private int port;

    private RestTemplate rest;

    @DynamicPropertySource
    static void migratedDataSource(DynamicPropertyRegistry registry) throws Exception {
        // 迁移产物库作为本上下文数据源（真实迁移脚本产出）
        MigrationFixture.ensureMigrated();
        registry.add("spring.datasource.url", MigrationFixture::dstUrl);
        registry.add("spring.datasource.username", MigrationFixture::user);
        registry.add("spring.datasource.password", MigrationFixture::password);
    }

    @AfterAll
    void cleanup() throws Exception {
        MigrationFixture.dropAll();
    }

    @Test
    void migrated_admin_should_login_with_original_bcrypt_password() throws Exception {
        JsonNode body = login("old_admin", MigrationFixture.OLD_ADMIN_PASS);
        assertThat(body.get("code").asInt()).isEqualTo(0);
        JsonNode data = body.get("data");
        assertThat(data.get("accessToken").asText()).isNotBlank();
        assertThat(data.get("refreshToken").asText()).isNotBlank();
        assertThat(data.get("user").get("role").asText()).isEqualTo("ADMIN");
        assertThat(data.get("user").get("nickname").asText()).isEqualTo("老管理员");

        // 迁移后的 access 经网关注入身份后可用（模拟透传头，02 §4）
        HttpHeaders headers = userHeaders(data.get("accessToken").asText());
        ResponseEntity<String> me = client().exchange("http://localhost:" + port + "/me", HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        JsonNode meBody = MAPPER.readTree(me.getBody());
        assertThat(me.getStatusCode().value()).isEqualTo(200);
        assertThat(meBody.get("code").asInt()).isEqualTo(0);
        assertThat(meBody.get("data").get("username").asText()).isEqualTo("old_admin");
    }

    @Test
    void migrated_wx_bound_user_should_login_with_original_password() throws Exception {
        JsonNode body = login("old_wxuser", MigrationFixture.OLD_WX_PASS);
        assertThat(body.get("code").asInt()).isEqualTo(0);
        assertThat(body.get("data").get("user").get("username").asText()).isEqualTo("old_wxuser");
    }

    @Test
    void migrated_regular_user_should_login_and_reject_wrong_password() throws Exception {
        assertThat(login("old_user", MigrationFixture.OLD_USER_PASS).get("code").asInt()).isEqualTo(0);

        ResponseEntity<String> wrong = client().exchange("http://localhost:" + port + "/auth/login",
                HttpMethod.POST, jsonBody(Map.of("username", "old_user", "password", "totally-wrong")),
                String.class);
        JsonNode body = MAPPER.readTree(wrong.getBody());
        assertThat(wrong.getStatusCode().value()).isEqualTo(401);
        assertThat(body.get("code").asText()).isEqualTo("U2101");
    }

    // ---- helpers ----

    private JsonNode login(String username, String password) throws Exception {
        ResponseEntity<String> resp = client().exchange("http://localhost:" + port + "/auth/login",
                HttpMethod.POST, jsonBody(Map.of("username", username, "password", password)),
                String.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        return MAPPER.readTree(resp.getBody());
    }

    /** 模拟网关注入身份头（02 §4）。 */
    private HttpHeaders userHeaders(String access) throws Exception {
        String[] parts = access.split("\\.");
        JsonNode payload = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1]));
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(payload.get("uid").asLong()));
        headers.set("X-User-Name", payload.path("uname").asText());
        headers.set("X-User-Role", payload.path("role").asText());
        return headers;
    }

    private HttpEntity<Map<String, String>> jsonBody(Map<String, String> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }

    /** 裸 RestTemplate（JDK HttpClient 工厂 + 不抛 4xx）：原样拿到语义化状态码与 envelope。 */
    private RestTemplate client() {
        if (rest == null) {
            JdkClientHttpRequestFactory factory =
                    new JdkClientHttpRequestFactory(java.net.http.HttpClient.newHttpClient());
            rest = new RestTemplate(factory);
            rest.setErrorHandler(new ResponseErrorHandler() {
                @Override
                public boolean hasError(ClientHttpResponse response) {
                    return false;
                }

                @Override
                public void handleError(ClientHttpResponse response) {
                    // no-op：由断言核验语义化状态码
                }
            });
        }
        return rest;
    }
}
