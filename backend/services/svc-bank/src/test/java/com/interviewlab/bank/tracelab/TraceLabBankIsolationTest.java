package com.interviewlab.bank.tracelab;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC7 隔离红线（bank 侧，docs/08 §2.4）：默认 profile / 默认配置下——
 * 内部探针控制器与属性零装配，业务行为与基线完全一致。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
class TraceLabBankIsolationTest extends com.interviewlab.bank.OfflineStorage {

    @Autowired
    private ApplicationContext context;

    @Test
    void default_context_has_zero_probe_beans() {
        assertThat(context.getBeansOfType(InternalTraceProbeController.class)).isEmpty();
        assertThat(context.getBeansOfType(BankTraceLabProperties.class)).isEmpty();
    }
}
