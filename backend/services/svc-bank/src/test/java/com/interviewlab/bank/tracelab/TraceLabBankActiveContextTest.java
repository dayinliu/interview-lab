package com.interviewlab.bank.tracelab;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * bank 侧 trace-lab 激活态核验（docs/08 §3）：探针在位、normal 双只读成功信封、
 * error 经真实全局处理器映射 404 B3101、internal 边界外部特征头 403 O2101、
 * 白名单外场景 400 G0101、TraceIdFilter 请求号响应头沿用。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "interviewlab.trace-lab.enabled=true",
                "interviewlab.trace-lab.fault-enabled=true"
        })
@ActiveProfiles({"test", "trace-lab"})
class TraceLabBankActiveContextTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TestRestTemplate restTemplate;

    @MockBean
    private JdbcTemplate jdbcTemplate;

    @MockBean
    private StringRedisTemplate stringRedisTemplate;

    @MockBean
    @SuppressWarnings("unchecked")
    private ValueOperations<String, String> valueOperations;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void stubReadonlyOps() {
        given(jdbcTemplate.queryForObject(anyString(), any(Class.class))).willReturn(1);
        given(stringRedisTemplate.opsForValue()).willReturn(valueOperations);
    }

    @Test
    void probe_beans_are_registered_when_dual_gate_satisfied() {
        assertThat(context.getBeansOfType(InternalTraceProbeController.class)).hasSize(1);
        assertThat(context.getBean(BankTraceLabProperties.class).isEnabled()).isTrue();
    }

    @Test
    void normal_scenario_returns_fixed_ok_envelope() throws Exception {
        ResponseEntity<String> response = restTemplate
                .getForEntity("/internal/bank/_trace/probe?scenario=normal", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst("X-Request-Id")).matches("[0-9a-f]{32}");
        Map<String, Object> body = MAPPER.readValue(response.getBody(), new TypeReference<>() { });
        assertThat(body.get("code")).isEqualTo(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data).containsEntry("status", "ok");
        assertThat(data).containsEntry("swTraceId", "-");
    }

    @Test
    void error_scenario_maps_to_404_b3101_through_real_handler() throws Exception {
        ResponseEntity<String> response = restTemplate
                .getForEntity("/internal/bank/_trace/probe?scenario=error", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        Map<String, Object> body = MAPPER.readValue(response.getBody(), new TypeReference<>() { });
        assertThat(body.get("code")).isEqualTo(ErrorCode.B3101.getCode());
    }

    @Test
    void internal_probe_with_external_forward_header_is_rejected_403() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-Forwarded-For", "10.1.2.3");
        ResponseEntity<String> response = restTemplate.exchange(
                "/internal/bank/_trace/probe?scenario=normal", HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        assertThat(response.getStatusCode())
                .as("InternalAccessFilter 外部特征头拦截原样保留").isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).contains(ErrorCode.O2101.getCode());
    }

    @Test
    void arbitrary_scenario_is_controlled_rejected_400_g0101() throws Exception {
        ResponseEntity<String> response = restTemplate
                .getForEntity("/internal/bank/_trace/probe?scenario=NORMAL", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> body = MAPPER.readValue(response.getBody(), new TypeReference<>() { });
        assertThat(body.get("code")).isEqualTo(ErrorCode.G0101.getCode());
    }
}
