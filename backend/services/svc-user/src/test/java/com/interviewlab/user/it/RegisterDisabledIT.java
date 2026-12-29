package com.interviewlab.user.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.user.UserServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A1 注册关闭 L2（rev-qual 快改补 IT）：register-enabled=false → 403 U2103。
 * 开关系 @TestPropertySource 注入（M1 环境变量承载，M6 sys_config 接管）。
 */
@SpringBootTest(classes = UserServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@TestPropertySource(properties = "v2.user.register-enabled=false")
@Sql("classpath:sql/truncate-user-tables.sql")
class RegisterDisabledIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @LocalServerPort
    private int port;

    private RestTemplate rest;

    @BeforeEach
    void setUpClient() {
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
    }

    @Test
    void a1_register_should_return_403_u2103_when_register_disabled() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange(
                "http://localhost:" + port + "/auth/register", HttpMethod.POST,
                new HttpEntity<>(MAPPER.writeValueAsString(Map.of(
                        "username", unique("closed"), "password", "passw0rd1")), headers),
                String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
        JsonNode body = MAPPER.readTree(response.getBody());
        assertThat(body.path("code").asText()).isEqualTo("U2103");
        assertThat(body.path("message").asText()).isEqualTo("注册功能未开放");
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }
}
