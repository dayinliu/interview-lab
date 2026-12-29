package com.interviewlab.exam.tracelab;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * trace-lab 激活态装配核验（docs/08 §3）：profile + enabled 双门禁同时满足——
 * 探针控制器 / ProbeBankClient Feign 代理 / 专用线程池 / 属性全部在位；
 * 场景白名单 400 受控拒绝；normal 调用经 Feign（本地静态发现 → 127.0.0.1:8102）
 * 失败时兜底 500 G9901 可辨识（实测阶段由真实 bank 补齐链路）。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "interviewlab.trace-lab.enabled=true",
                "interviewlab.trace-lab.fault-enabled=true"
        })
@ActiveProfiles({"test", "trace-lab"})
class TraceLabActiveContextTest extends com.interviewlab.exam.OfflineStorage {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void trace_lab_beans_are_registered_when_dual_gate_satisfied() {
        assertThat(context.getBeansOfType(TraceProbeController.class)).hasSize(1);
        assertThat(context.getBeansOfType(ProbeBankClient.class)).hasSize(1);
        assertThat(context.getBeansOfType(TraceLabProperties.class)).hasSize(1);
        assertThat(context.getBeansOfType(ThreadPoolExecutor.class)).hasSize(1);
        // 显式开启双重门禁后均生效（application-trace-lab.yml 默认均为 false）
        assertThat(context.getBean(TraceLabProperties.class).isEnabled()).isTrue();
        assertThat(context.getBean(TraceLabProperties.class).isFaultEnabled()).isTrue();
    }

    @Test
    void arbitrary_scenario_is_controlled_rejected_400_g0101() throws Exception {
        ResponseEntity<String> response = restTemplate
                .getForEntity("/_trace/probe?scenario=delay=2s", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> body = MAPPER.readValue(response.getBody(), new TypeReference<>() { });
        assertThat(body.get("code")).isEqualTo(ErrorCode.G0101.getCode());
    }

    @Test
    void normal_scenario_reaches_feign_and_failure_is_identifiable() throws Exception {
        // 本地测试无 bank 实例：静态发现 127.0.0.1:8102 连接拒绝 → 未捕获 FeignException
        // → 全局处理器兜底 500 G9901（链路装配完整可辨识；真实链路由实测阶段补齐）
        ResponseEntity<String> response = restTemplate
                .getForEntity("/_trace/probe?scenario=normal", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        Map<String, Object> body = MAPPER.readValue(response.getBody(), new TypeReference<>() { });
        assertThat(body.get("code")).isEqualTo(ErrorCode.G9901.getCode());
        assertThat(response.getHeaders().getFirst("X-Request-Id")).matches("[0-9a-f]{32}");
    }
}
