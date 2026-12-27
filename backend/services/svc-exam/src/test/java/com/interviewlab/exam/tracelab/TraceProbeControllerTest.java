package com.interviewlab.exam.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import feign.FeignException;
import feign.Request;
import feign.Response;
import feign.RetryableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * TraceProbeController 全场景单测（docs/08 §4 故障矩阵 + AC4/AC7）：
 * normal/error/timeout/async、fault-enabled 门禁、async 跨线程无串号/拒绝策略/中断恢复。
 */
class TraceProbeControllerTest {

    private static final String REQUEST_ID = "0123456789abcdef0123456789abcdef";

    private final ProbeBankClient bank = mock(ProbeBankClient.class);
    private final TraceLabProperties properties = new TraceLabProperties();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    private TraceProbeController controller(ThreadPoolExecutor executor) {
        return new TraceProbeController(bank, properties, executor);
    }

    /** 直接执行器（同步执行）：仅用于非 async 场景。 */
    private static ThreadPoolExecutor directExecutor() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(1));
    }

    private static Result<Map<String, Object>> bankOk() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "ok");
        data.put("jdbc", "executed");
        data.put("redis", "executed");
        return Result.ok(data, REQUEST_ID);
    }

    private static FeignException errorStatus(int status, String reason) {
        Request request = Request.create(Request.HttpMethod.GET, "/internal/bank/_trace/probe",
                Collections.emptyMap(), (byte[]) null, StandardCharsets.UTF_8, null);
        Response response = Response.builder()
                .status(status).reason(reason)
                .request(request).headers(Collections.emptyMap())
                .build();
        return FeignException.errorStatus("probe", response);
    }

    /** 真实读超时形态：RetryableException（extends FeignException）包装 SocketTimeout。 */
    private static RetryableException readTimeout(Request request) {
        return new RetryableException(504, "Read timed out", Request.HttpMethod.GET,
                new java.net.SocketTimeoutException("Read timed out"), (java.util.Date) null, request);
    }

    // ===== 门禁 =====

    @Test
    void normal_scenario_allowed_even_without_fault_enabled() {
        properties.setFaultEnabled(false);
        properties.setEnabled(true);
        given(bank.probe("normal")).willReturn(bankOk());
        MDC.put("traceId", REQUEST_ID);

        ResponseEntity<Result<Map<String, Object>>> response = controller(directExecutor()).probe("normal");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(Result.SUCCESS_CODE);
        assertThat(response.getBody().getTraceId()).isEqualTo(REQUEST_ID);
        assertThat(response.getBody().getData())
                .containsEntry("scenario", "normal")
                .as("swTraceId 无 Agent 规整为 '-'").containsEntry("swTraceId", "-");
    }

    @Test
    void fault_scenarios_rejected_with_g0101_when_fault_not_enabled() {
        properties.setFaultEnabled(false);
        for (String scenario : new String[]{"error", "timeout", "async"}) {
            assertThatThrownBy(() -> controller(directExecutor()).probe(scenario))
                    .as("scenario=" + scenario)
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getErrorCode())
                    .isEqualTo(ErrorCode.G0101);
        }
    }

    @Test
    void arbitrary_scenario_rejected_even_when_fault_enabled() {
        properties.setFaultEnabled(true);
        assertThatThrownBy(() -> controller(directExecutor()).probe("delay=2s"))
                .isInstanceOf(BizException.class);
    }

    // ===== error =====

    @Test
    void error_scenario_maps_bank_biz_error_to_g5301_degrade() {
        properties.setFaultEnabled(true);
        given(bank.probe("error")).willThrow(errorStatus(404, "NOT_FOUND"));

        ResponseEntity<Result<Map<String, Object>>> response = controller(directExecutor()).probe("error");

        assertThat(response.getStatusCode())
                .as("降级必须语义化 503，禁止 200 假成功").isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.G5301.getCode());
    }

    // ===== timeout =====

    @Test
    void timeout_scenario_maps_read_timeout_to_g5301_degrade() {
        properties.setFaultEnabled(true);
        Request request = Request.create(Request.HttpMethod.GET, "/x",
                Collections.emptyMap(), (byte[]) null, StandardCharsets.UTF_8, null);
        given(bank.probe("timeout")).willThrow(readTimeout(request));

        ResponseEntity<Result<Map<String, Object>>> response = controller(directExecutor()).probe("timeout");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.G5301.getCode());
    }

    @Test
    void timeout_scenario_with_plain_feign_exception_also_degrades() {
        properties.setFaultEnabled(true);
        given(bank.probe("timeout")).willThrow(errorStatus(504, "GATEWAY_TIMEOUT"));

        ResponseEntity<Result<Map<String, Object>>> response = controller(directExecutor()).probe("timeout");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    // ===== async =====

    private ThreadPoolExecutor smallPool(int threads, int queue) {
        return new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(queue), r -> {
            Thread t = new Thread(r, "trace-lab-test");
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Test
    void async_scenario_propagates_request_id_mdc_cross_thread_and_restores() throws Exception {
        properties.setFaultEnabled(true);
        ThreadPoolExecutor pool = smallPool(1, 1);
        try {
            AtomicReference<String> bankThreadName = new AtomicReference<>();
            AtomicReference<String> bankThreadMdc = new AtomicReference<>();
            given(bank.probe("normal")).willAnswer(inv -> {
                bankThreadName.set(Thread.currentThread().getName());
                bankThreadMdc.set(MDC.get("traceId"));
                return bankOk();
            });
            MDC.put("traceId", REQUEST_ID);

            ResponseEntity<Result<Map<String, Object>>> response = controller(pool).probe("async");

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(bankThreadName.get()).as("Feign 调用发生在池线程")
                    .isNotEqualTo(Thread.currentThread().getName());
            assertThat(bankThreadMdc.get()).as("跨线程请求号显式传递，无串号").isEqualTo(REQUEST_ID);

            // 线程复用防串号：任务结束后池线程 MDC 已恢复（旧值为空 → clear）
            AtomicReference<String> residual = new AtomicReference<>("unset");
            pool.submit(() -> residual.set(MDC.get("traceId"))).get(2, TimeUnit.SECONDS);
            assertThat(residual.get()).as("finally 恢复旧 MDC").isNull();

            assertThat(response.getBody().getData()).containsEntry("scenario", "async");
            @SuppressWarnings("unchecked")
            Result<Map<String, Object>> bankView =
                    (Result<Map<String, Object>>) response.getBody().getData().get("bank");
            assertThat(bankView.getTraceId()).as("bank 信封回显请求号").isEqualTo(REQUEST_ID);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void async_concurrent_requests_do_not_cross_contaminate_mdc() throws Exception {
        properties.setFaultEnabled(true);
        ThreadPoolExecutor pool = smallPool(2, 4);
        try {
            // CyclicBarrier 保证两组 bank 调用真实并发交错
            CyclicBarrier barrier = new CyclicBarrier(2);
            Set<String> seenMdc = java.util.concurrent.ConcurrentHashMap.newKeySet();
            given(bank.probe(anyString())).willAnswer(inv -> {
                seenMdc.add(MDC.get("traceId"));
                barrier.await(2, TimeUnit.SECONDS);
                return bankOk();
            });

            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread t1 = requestThread(pool, "traceId-a", error);
            Thread t2 = requestThread(pool, "traceId-b", error);
            t1.start();
            t2.start();
            t1.join(5000);
            t2.join(5000);

            assertThat(error.get()).as("并发请求均正常完成").isNull();
            assertThat(seenMdc).as("并发两组请求互不串号").containsExactlyInAnyOrder("traceId-a", "traceId-b");
        } finally {
            pool.shutdownNow();
        }
    }

    private Thread requestThread(ThreadPoolExecutor pool, String requestId, AtomicReference<Throwable> error) {
        return new Thread(() -> {
            MDC.put("traceId", requestId);
            try {
                controller(pool).probe("async");
            } catch (Throwable t) {
                error.set(t);
            } finally {
                MDC.clear();
            }
        }, "caller-" + requestId);
    }

    @Test
    void async_rejection_returns_controlled_g5301_fast() {
        properties.setFaultEnabled(true);
        // core=2 max=4 queue=8（与生产同构）：占满 4 运行 + 8 排队后第 13 个任务被拒
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 4, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(8), r -> {
            Thread t = new Thread(r, "trace-lab-test");
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.AbortPolicy());
        CountDownLatch release = new CountDownLatch(1);
        try {
            for (int i = 0; i < 12; i++) {
                pool.submit(() -> awaitRelease(release));
            }
            // 等待队列填满（4 运行 + 8 排队）
            long deadline = System.currentTimeMillis() + 5000;
            while (pool.getQueue().remainingCapacity() > 0 && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            assertThat(pool.getQueue().remainingCapacity()).as("池已饱和").isZero();

            long start = System.nanoTime();
            ResponseEntity<Result<Map<String, Object>>> response = controller(pool).probe("async");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.G5301.getCode());
            assertThat(elapsedMs).as("拒绝路径快速返回").isLessThan(1000);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private static void awaitRelease(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void async_interrupted_wait_restores_interrupt_flag_and_degrades() throws Exception {
        properties.setFaultEnabled(true);
        ThreadPoolExecutor pool = smallPool(1, 1);
        CountDownLatch bankBlocked = new CountDownLatch(1);
        try {
            given(bank.probe("normal")).willAnswer(inv -> {
                bankBlocked.countDown();
                new CountDownLatch(1).await(); // 阻塞至测试收尾释放（守护线程，进程安全）
                return bankOk();
            });
            MDC.put("traceId", REQUEST_ID);

            AtomicReference<ResponseEntity<Result<Map<String, Object>>>> response = new AtomicReference<>();
            AtomicBoolean interruptRestored = new AtomicBoolean(false);
            Thread caller = new Thread(() -> {
                response.set(controller(pool).probe("async"));
                interruptRestored.set(Thread.currentThread().isInterrupted());
            });
            caller.start();
            assertThat(bankBlocked.await(2, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();
            caller.join(5000);

            assertThat(response.get()).isNotNull();
            assertThat(response.get().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(interruptRestored.get()).as("中断标记必须恢复").isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void async_bank_failure_wraps_to_controlled_degrade() {
        properties.setFaultEnabled(true);
        ThreadPoolExecutor pool = smallPool(1, 1);
        try {
            given(bank.probe("normal")).willThrow(errorStatus(404, "NOT_FOUND"));
            ResponseEntity<Result<Map<String, Object>>> response = controller(pool).probe("async");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.G5301.getCode());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void error_and_timeout_non_exception_paths_call_bank_only_once() {
        properties.setFaultEnabled(true);
        given(bank.probe("error")).willReturn(bankOk());
        given(bank.probe("timeout")).willReturn(bankOk());
        ThreadPoolExecutor pool = directExecutor();
        try {
            ResponseEntity<Result<Map<String, Object>>> errResp = controller(pool).probe("error");
            ResponseEntity<Result<Map<String, Object>>> toResp = controller(pool).probe("timeout");
            assertThat(errResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(toResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            verify(bank, times(1)).probe("error");
            verify(bank, times(1)).probe("timeout");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void async_clears_stale_pool_mdc_when_parent_mdc_is_null() throws Exception {
        properties.setFaultEnabled(true);
        ThreadPoolExecutor pool = smallPool(1, 1);
        try {
            // 预先在唯一池线程里留下脏 MDC
            pool.submit(() -> MDC.put("traceId", "stale-pool-trace-id")).get(2, TimeUnit.SECONDS);
            MDC.clear(); // 父线程 MDC 为 null
            AtomicReference<String> seenInWorker = new AtomicReference<>("UNSET");
            given(bank.probe("normal")).willAnswer(inv -> {
                seenInWorker.set(MDC.get("traceId"));
                return bankOk();
            });

            ResponseEntity<Result<Map<String, Object>>> response = controller(pool).probe("async");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(seenInWorker.get()).as("父线程无 MDC 时必须清空池线程旧 MDC").isNull();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void async_wait_timeout_cancels_task_and_degrades() {
        properties.setFaultEnabled(true);
        ThreadPoolExecutor pool = smallPool(1, 1);
        try {
            given(bank.probe("normal")).willAnswer(inv -> {
                Thread.sleep(5000);
                return bankOk();
            });
            ResponseEntity<Result<Map<String, Object>>> response = controller(pool).probe("async");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.G5301.getCode());
        } finally {
            pool.shutdownNow();
        }
    }
}
