package com.interviewlab.ai.config;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * rev-arch F9① / rev-sec S3 / rev-style V1 回归：aiStreamExecutor 必须是
 * <b>有界</b>线程池（16 线程 + ArrayBlockingQueue(64) + AbortPolicy）——
 * 旧实现 newFixedThreadPool（无界队列）使注释宣称的「拒绝→关流」路径不存在，
 * 流停滞场景下任务无限堆积。拒绝路径（提交超过 线程+队列 容量 →
 * RejectedExecutionException）由控制器捕获后对已接受连接 sendError+complete。
 */
class AiExecutorConfigTest {

    @Test
    @SuppressWarnings("unchecked")
    void stream_executor_should_be_bounded_and_reject_on_saturation() throws Exception {
        ThreadPoolExecutor pool = (ThreadPoolExecutor)
                new AiExecutorConfig().aiStreamExecutor();
        try {
            assertThat(pool.getCorePoolSize()).isEqualTo(AiExecutorConfig.STREAM_POOL_SIZE);
            assertThat(pool.getMaximumPoolSize()).isEqualTo(AiExecutorConfig.STREAM_POOL_SIZE);
            assertThat(pool.getQueue()).isInstanceOf(ArrayBlockingQueue.class);
            assertThat(pool.getQueue().remainingCapacity())
                    .isEqualTo(AiExecutorConfig.STREAM_QUEUE_CAPACITY);
            assertThat(pool.getRejectedExecutionHandler())
                    .isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);

            // 占满线程（16）+ 队列（64）后再次提交 → Abort 拒绝（控制器 catch 关流）
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch started = new CountDownLatch(AiExecutorConfig.STREAM_POOL_SIZE);
            for (int i = 0; i < AiExecutorConfig.STREAM_POOL_SIZE + AiExecutorConfig.STREAM_QUEUE_CAPACITY;
                 i++) {
                pool.execute(() -> {
                    started.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertThat(started.await(5, TimeUnit.SECONDS))
                    .as("16 个工作线程全部启动").isTrue();
            assertThatThrownBy(() -> pool.execute(() -> { }))
                    .as("饱和后再提交必须拒绝（而非静默入无界队列）")
                    .isInstanceOf(RejectedExecutionException.class);
        } finally {
            releaseQuietly(pool);
        }
    }

    private static void releaseQuietly(ThreadPoolExecutor pool) {
        pool.shutdownNow();
    }

    @Test
    void scoring_executor_should_stay_single_threaded() throws Exception {
        java.util.concurrent.ExecutorService pool =
                (java.util.concurrent.ExecutorService) new AiExecutorConfig().scoringExecutor();
        try {
            java.util.Set<String> threadNames = java.util.concurrent.ConcurrentHashMap.newKeySet();
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(2);
            pool.execute(() -> {
                threadNames.add(Thread.currentThread().getName());
                done.countDown();
            });
            pool.execute(() -> {
                threadNames.add(Thread.currentThread().getName());
                done.countDown();
            });
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(threadNames).as("评分任务串行于同一单线程")
                    .containsExactly("ai-scoring");
        } finally {
            pool.shutdownNow();
        }
    }
}
