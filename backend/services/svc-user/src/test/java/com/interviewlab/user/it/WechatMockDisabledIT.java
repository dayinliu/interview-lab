package com.interviewlab.user.it;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.user.UserServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 微信 mock 关闭态（任务 AC2）：A8 如实返回关闭、A9/A11 → 403 U2104。
 */
@SpringBootTest(classes = UserServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@TestPropertySource(properties = "v2.user.wechat.mock-enabled=false")
@Sql("classpath:sql/truncate-user-tables.sql")
class WechatMockDisabledIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private TestRestTemplate rest;

    @Test
    void a8_config_should_report_disabled() throws Exception {
        org.springframework.http.ResponseEntity<String> resp = rest.getForEntity("/auth/wechat/config", String.class);
        com.fasterxml.jackson.databind.JsonNode body = MAPPER.readTree(resp.getBody());
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(body.get("code").asInt()).isEqualTo(0);
        assertThat(body.get("data").get("mockEnabled").asBoolean()).isFalse();
    }

    @Test
    void a9_qrcode_should_reject_u2104_when_disabled() throws Exception {
        org.springframework.http.ResponseEntity<String> resp = rest.postForEntity("/auth/wechat/qrcode", null, String.class);
        com.fasterxml.jackson.databind.JsonNode body = MAPPER.readTree(resp.getBody());
        assertThat(resp.getStatusCode().value()).isEqualTo(403);
        assertThat(body.get("code").asText()).isEqualTo("U2104");
    }

    @Test
    void a11_confirm_should_reject_u2104_when_disabled() throws Exception {
        org.springframework.http.ResponseEntity<String> resp = rest.postForEntity(
                "/auth/wechat/mock/confirm?ticket=whatever", null, String.class);
        com.fasterxml.jackson.databind.JsonNode body = MAPPER.readTree(resp.getBody());
        assertThat(resp.getStatusCode().value()).isEqualTo(403);
        assertThat(body.get("code").asText()).isEqualTo("U2104");
    }

    /** A10 状态查询对 mock 关闭态不报错：无票据自然返回 EXPIRED（前端轮询安全收尾）。 */
    @Test
    void a10_status_should_return_expired_when_disabled() throws Exception {
        org.springframework.http.ResponseEntity<String> resp = rest.getForEntity(
                "/auth/wechat/status?ticket=not-issued-ticket", String.class);
        com.fasterxml.jackson.databind.JsonNode body = MAPPER.readTree(resp.getBody());
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(body.get("code").asInt()).isEqualTo(0);
        assertThat(body.get("data").get("state").asText()).isEqualTo("EXPIRED");
    }
}
