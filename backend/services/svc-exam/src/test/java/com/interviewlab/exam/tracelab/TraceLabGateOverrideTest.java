package com.interviewlab.exam.tracelab;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.concurrent.ThreadPoolExecutor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC7 双门禁独立核验：即使 trace-lab profile 已激活，
 * 未显式传入 {@code interviewlab.trace-lab.enabled=true}（默认 false）仍必须零探针 Bean——
 * 证明 @Profile 与 @ConditionalOnProperty 两道门禁各自独立生效，防误激活 profile 暴露探针。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles({"test", "trace-lab"})
class TraceLabGateOverrideTest extends com.interviewlab.exam.OfflineStorage {

    @Autowired
    private ApplicationContext context;

    @Test
    void property_gate_disables_probe_beans_even_in_trace_lab_profile() {
        assertThat(context.getBeansOfType(TraceProbeController.class)).isEmpty();
        assertThat(context.getBeansOfType(ProbeBankClient.class)).isEmpty();
        assertThat(context.getBeansOfType(TraceLabProperties.class)).isEmpty();
        assertThat(context.getBeansOfType(ThreadPoolExecutor.class)).isEmpty();
    }
}
