package com.interviewlab.bank.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * bank 内部探针单测（docs/08 §3）：normal 无条件双只读（JDBC SELECT 1 + Redis GET，
 * 未命中也算成功、不记录返回值）、error 固定 B3101、timeout 固定 1500ms 与中断及时退出、
 * fault-enabled 门禁。
 */
class InternalTraceProbeControllerTest {

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
    private final BankTraceLabProperties properties = new BankTraceLabProperties();

    private InternalTraceProbeController controller;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        given(jdbcTemplate.queryForObject(anyString(), any(Class.class))).willReturn(1);
        given(redisTemplate.opsForValue()).willReturn(valueOps);
        controller = new InternalTraceProbeController(jdbcTemplate, redisTemplate, properties);
    }

    @AfterEach
    void clearInterruptAndMdc() {
        Thread.interrupted(); // 清除测试遗留中断标记
        MDC.clear();
    }

    @Test
    void normal_executes_both_readonly_ops_and_returns_fixed_envelope() {
        MDC.put("traceId", "0123456789abcdef0123456789abcdef");

        ResponseEntity<Result<java.util.Map<String, Object>>> response = controller.probe("normal");

        verify(jdbcTemplate).queryForObject("SELECT 1", Integer.class);
        verify(valueOps).get("m02:probe:sentinel");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getCode()).isEqualTo(Result.SUCCESS_CODE);
        assertThat(response.getBody().getData())
                .containsEntry("status", "ok")
                .containsEntry("jdbc", "executed")
                .containsEntry("redis", "executed")
                .as("swTraceId 无 Agent 规整为 '-'").containsEntry("swTraceId", "-");
    }

    @Test
    void normal_redis_miss_counts_as_success() {
        given(valueOps.get(anyString())).willReturn(null); // 未命中

        ResponseEntity<Result<java.util.Map<String, Object>>> response = controller.probe("normal");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getData()).containsEntry("status", "ok");
    }

    @Test
    void normal_jdbc_failure_propagates_and_skips_nothing_before_it() {
        given(jdbcTemplate.queryForObject(anyString(), any(Class.class)))
                .willThrow(new org.springframework.dao.DataAccessResourceFailureException("connect refused"));

        assertThatThrownBy(() -> controller.probe("normal"))
                .as("连接失败必须可辨识——异常直接抛给全局处理器")
                .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    }

    @Test
    void error_scenario_throws_fixed_b3101_biz_exception() {
        properties.setFaultEnabled(true);

        assertThatThrownBy(() -> controller.probe("error"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.B3101);
    }

    @Test
    void fault_scenarios_rejected_with_g0101_when_fault_not_enabled() {
        properties.setFaultEnabled(false);
        assertThatThrownBy(() -> controller.probe("error")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> controller.probe("timeout")).isInstanceOf(BizException.class);
        verify(jdbcTemplate, never()).queryForObject(anyString(), any(Class.class));
    }

    @Test
    void timeout_scenario_sleeps_fixed_delay_then_returns_ok() {
        properties.setFaultEnabled(true);
        long start = System.nanoTime();

        ResponseEntity<Result<java.util.Map<String, Object>>> response = controller.probe("timeout");

        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertThat(elapsedMs).as("固定延迟 1500ms（±500ms 时钟余量）").isBetween(1300L, 2500L);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getData()).containsEntry("status", "ok");
    }

    @Test
    void timeout_scenario_returns_promptly_when_interrupted() {
        properties.setFaultEnabled(true);
        long start = System.nanoTime();
        Thread.currentThread().interrupt(); // 预置中断标记 → sleep 立即抛 InterruptedException

        ResponseEntity<Result<java.util.Map<String, Object>>> response = controller.probe("timeout");

        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertThat(elapsedMs).as("中断后及时退出，不睡满 1500ms").isLessThan(500);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.G5301.getCode());
        assertThat(Thread.interrupted()).as("中断标记必须恢复").isTrue();
    }
}
