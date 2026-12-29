package com.interviewlab.exam.tracelab;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.concurrent.ThreadPoolExecutor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC7 隔离红线（docs/08 §2.4）：默认 profile / 默认配置下——
 * <b>零探针 Bean</b>：探针控制器、ProbeBankClient Feign 代理、属性与专用线程池全部缺席，
 * 业务行为与基线完全一致。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
class TraceLabIsolationTest extends com.interviewlab.exam.OfflineStorage {

    @Autowired
    private ApplicationContext context;

    @Test
    void default_context_has_zero_probe_beans() {
        assertThat(context.getBeansOfType(TraceProbeController.class)).isEmpty();
        assertThat(context.getBeansOfType(ProbeBankClient.class)).isEmpty();
        assertThat(context.getBeansOfType(TraceLabProperties.class)).isEmpty();
        assertThat(context.getBeansOfType(ThreadPoolExecutor.class)).isEmpty();
    }
}
