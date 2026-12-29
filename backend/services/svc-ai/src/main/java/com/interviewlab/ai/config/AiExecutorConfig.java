package com.interviewlab.ai.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * svc-ai 线程与时间装配。
 *
 * <ul>
 *   <li>aiStreamExecutor：SSE 上游流式任务执行器（I7/I9/I10 开流后的 upstream 消费）。
 *       <b>有界 16 线程 + 有界队列（64）+ Abort 拒绝策略</b>（rev-arch F9①/rev-sec S3
 *       修复——旧实现 newFixedThreadPool 为无界队列，注释宣称的「拒绝→关流」路径实际
 *       不存在）：并发超限时任务在入队/提交处抛 {@code RejectedExecutionException}，
 *       控制器捕获后对已接受的连接 sendError+complete（05 §3 error 事件形制），
 *       连接不产生 delta 即关闭，不吊空客户端；</li>
 *   <li>scoringExecutor：I11 异步评分（单线程，评分天然串行且含上游调用；
 *       上游读停滞由 DeepSeekClient watchdog 兜底释放，单线程不再可被永久占死）；</li>
 *   <li>heartbeatScheduler：SSE 15s 心跳共享调度器（05 §3）；</li>
 *   <li>Clock：配额日切/限流窗口可注入（L1 用固定时钟断言日切边界）。</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(AiServiceProperties.class)
public class AiExecutorConfig {

    /** SSE 流任务队列容量（有界；积压上限，超出即拒绝并关流）。 */
    public static final int STREAM_QUEUE_CAPACITY = 64;

    /** 流线程池大小（02 §7 容量口径不变）。 */
    public static final int STREAM_POOL_SIZE = 16;

    @Bean(name = "aiStreamExecutor", destroyMethod = "shutdownNow")
    public Executor aiStreamExecutor() {
        AtomicInteger seq = new AtomicInteger();
        return new ThreadPoolExecutor(STREAM_POOL_SIZE, STREAM_POOL_SIZE, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(STREAM_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "ai-stream-" + seq.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                },
                // Abort：拒绝异常上抛给控制器（已接受连接 sendError+complete 关流）
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean(name = "scoringExecutor", destroyMethod = "shutdownNow")
    public Executor scoringExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ai-scoring");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Bean(destroyMethod = "shutdownNow")
    public ScheduledExecutorService heartbeatScheduler() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ai-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Bean
    public Clock aiClock() {
        return Clock.systemDefaultZone();
    }
}
