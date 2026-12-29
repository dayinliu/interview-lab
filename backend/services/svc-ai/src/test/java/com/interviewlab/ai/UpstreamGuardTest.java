package com.interviewlab.ai;

import com.interviewlab.ai.integration.ClientAbortedException;
import com.interviewlab.ai.integration.UpstreamException;
import com.interviewlab.ai.integration.UpstreamGuard;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 上游熔断状态机 L1（06 §2 必测清单：svc-ai 上游超时熔断状态机；02 §7 冻结：
 * 异常比例 50%、半开探测）。真实 Sentinel DegradeRule（sentinel-core）驱动的
 * CLOSED→OPEN→HALF_OPEN→CLOSED/OPEN 转换断言，非 mock 状态模拟：
 * <ul>
 *   <li>异常计数仅统计经 {@code Tracer.trace} 的业务异常；</li>
 *   <li>比例超阈 → 后续调用 BlockException → UpstreamException（A5201 语义）；</li>
 *   <li>ClientAborted（客户端中断取消上游）不计入失败统计；</li>
 *   <li>恢复窗口过后半开单探测：成功 → CLOSED。</li>
 * </ul>
 */
class UpstreamGuardTest {

    /** 测试专用唯一资源名（Sentinel 规则表 JVM 全局，资源名隔离防用例互扰）。 */
    private final UpstreamGuard guard = new UpstreamGuard();

    // Sentinel 按整段时间分桶。避开桶末端，防止冷启动时同一批请求跨桶。
    @org.junit.jupiter.api.BeforeEach
    void alignStatisticsWindow() throws InterruptedException {
        long remaining = 10000 - System.currentTimeMillis() % 10000;
        if (remaining < 1500) Thread.sleep(remaining + 10);
    }

    @Test
    void should_block_with_upstream_exception_after_error_ratio_exceeded() {
        String resource = "test-breaker-open-" + System.nanoTime();
        // 窗口 10s / 最小 4 次 / 阈值 50% / 恢复 1s——4 次中 2 次失败即达 50%
        guard.registerRule(resource, 0.5, 10000, 4, 1);

        assertThat(callOk(guard, resource)).isEqualTo("ok");
        assertThat(callFail(guard, resource)).isEqualTo("fail");
        assertThat(callFail(guard, resource)).isEqualTo("fail");
        assertThat(callFail(guard, resource)).isEqualTo("fail");

        // 异常比例 3/4 = 75% > 阈值 50% → OPEN：下一次被 Sentinel 拒绝并归一 UpstreamException
        assertThatThrownBy(() -> guard.execute(resource, () -> "ok"))
                .isInstanceOf(UpstreamException.class)
                .hasMessageContaining("熔断");
    }

    @Test
    void should_not_count_client_abort_as_upstream_failure() {
        String resource = "test-breaker-abort-" + System.nanoTime();
        guard.registerRule(resource, 0.5, 10000, 4, 1);

        // 3 次客户端中断（业务上=取消上游）不计数 → 第 4 次成功调用仍放行
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> guard.execute(resource, () -> {
                throw new ClientAbortedException("客户端中断", null);
            })).isInstanceOf(ClientAbortedException.class);
        }
        assertThat(callOk(guard, resource)).isEqualTo("ok");
        assertThat(callOk(guard, resource)).isEqualTo("ok");
        assertThat(callOk(guard, resource)).isEqualTo("ok");
        // 0/6 异常 → 依然 CLOSED
        assertThat(callOk(guard, resource)).isEqualTo("ok");
    }

    @Test
    void should_half_open_and_recover_after_recover_window() throws InterruptedException {
        String resource = "test-breaker-half-open-" + System.nanoTime();
        guard.registerRule(resource, 0.5, 10000, 2, 1);

        assertThat(callFail(guard, resource)).isEqualTo("fail");
        assertThat(callFail(guard, resource)).isEqualTo("fail");
        // 2/2 失败 → OPEN
        assertThatThrownBy(() -> guard.execute(resource, () -> "ok"))
                .isInstanceOf(UpstreamException.class);

        // 恢复窗口 1s 后：半开探测放行，成功即 CLOSED（后续稳定放行）
        Thread.sleep(1200);
        assertThat(callOk(guard, resource)).isEqualTo("ok");
        assertThat(callOk(guard, resource)).isEqualTo("ok");
        assertThat(callOk(guard, resource)).isEqualTo("ok");
    }

    @Test
    void should_reopen_when_half_open_probe_fails() throws InterruptedException {
        String resource = "test-breaker-probe-fail-" + System.nanoTime();
        guard.registerRule(resource, 0.5, 10000, 2, 1);

        assertThat(callFail(guard, resource)).isEqualTo("fail");
        assertThat(callFail(guard, resource)).isEqualTo("fail");
        assertThatThrownBy(() -> guard.execute(resource, () -> "ok"))
                .isInstanceOf(UpstreamException.class);

        Thread.sleep(1200);
        // 半开探测失败 → 重新 OPEN
        assertThat(callFail(guard, resource)).isEqualTo("fail");
        assertThatThrownBy(() -> guard.execute(resource, () -> "ok"))
                .isInstanceOf(UpstreamException.class);
    }

    private String callOk(UpstreamGuard guard, String resource) {
        return guard.execute(resource, () -> "ok");
    }

    /** 受保护的业务失败：经 Tracer.trace 计入异常统计后原样抛出，此处捕获转为标记。 */
    private String callFail(UpstreamGuard guard, String resource) {
        try {
            return guard.execute(resource, () -> {
                throw new IllegalStateException("simulated upstream failure");
            });
        } catch (IllegalStateException e) {
            return "fail";
        }
    }
}
