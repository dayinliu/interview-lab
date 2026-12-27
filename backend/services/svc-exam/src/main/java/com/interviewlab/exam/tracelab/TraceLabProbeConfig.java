package com.interviewlab.exam.tracelab;

import org.apache.skywalking.apm.toolkit.trace.CallableWrapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * trace-lab 探针装配入口（M0-2，docs/08 §2.4 / §3，AC7 隔离核心）：
 *
 * <p><b>双重开关门禁</b>：{@code @Profile("trace-lab")} +
 * {@code @ConditionalOnProperty(interviewlab.trace-lab.enabled=true)} 同时满足才加载。
 * 默认配置/生产运行：<b>零探针 Bean</b>——ProbeBankClient Feign 代理、有界线程池、
 * 探针控制器全部缺席，业务行为与基线完全一致。</p>
 *
 * <p>装配内容：独立 {@link ProbeBankClient} Feign 代理（@EnableFeignClients 独立注册，
 * 不触碰启动类现有 clients 列表）+ 专用有界线程池（core=2, max=4, queue=8,
 * AbortPolicy——拒绝时快速返回受控失败）。</p>
 */
@Configuration
@Profile("trace-lab")
@ConditionalOnProperty(prefix = "interviewlab.trace-lab", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(TraceLabProperties.class)
@EnableFeignClients(clients = ProbeBankClient.class)
public class TraceLabProbeConfig {

    /**
     * 专用有界线程池：core=2 / max=4 / queue=8 / AbortPolicy（08 §4 异步场景——
     * 拒绝任务时快速返回受控失败；具名线程便于观测线程释放）。
     * 构造为 ThreadPoolExecutor 具体类型：拒绝测试需 submit 精确语义（无代理包装）。
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor traceLabExecutor() {
        return new ThreadPoolExecutor(
                2, 4,
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(8),
                r -> {
                    Thread t = new Thread(r, "trace-lab-async-" + tSeq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                // AbortPolicy：submit 抛 RejectedExecutionException（受控捕获 → 快速降级）
                new ThreadPoolExecutor.AbortPolicy());
    }

    private static final java.util.concurrent.atomic.AtomicInteger tSeq =
            new java.util.concurrent.atomic.AtomicInteger();

    /** CallableWrapper 单次包装（toolkit no-op 安全：未挂 Agent 时原样委托）。 */
    static <V> java.util.concurrent.Callable<V> wrapForTrace(java.util.concurrent.Callable<V> task) {
        return CallableWrapper.of(task);
    }
}
