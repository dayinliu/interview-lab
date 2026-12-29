package com.interviewlab.ai.integration;

import com.alibaba.csp.sentinel.Entry;
import com.alibaba.csp.sentinel.SphU;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * DeepSeek 上游 Sentinel 熔断守卫（02 §7：svc-ai→DeepSeek 异常比例 50%、半开探测）。
 *
 * <p>直接使用 sentinel-core（版本冻结 1.8.6，03 §2；见 pom 注释：服务侧无需 starter
 * 的 transport/metrics 线程）。规则于启动时按 AiServiceProperties 注册进
 * {@link DegradeRuleManager}（合并既有规则——Sentinel 规则表为 JVM 全局，测试以
 * 唯一资源名隔离）；规则 jar 内默认加载保证离线可用（02 §7），dashboard/Nacos
 * 推送覆盖自 M7 ops profile 接管。</p>
 *
 * <p>超时/异常由业务callable 抛出 → Sentinel 计为异常；异常比例超阈 → OPEN
 * （后续调用 {@link BlockException} → 归一 {@link UpstreamException}，调用方映射
 * 502 A5201）；恢复窗口过后 HALF_OPEN 单探测，成功即 CLOSED。</p>
 */
@Component
public class UpstreamGuard {

    private static final Logger log = LoggerFactory.getLogger(UpstreamGuard.class);

    /**
     * 注册熔断规则（合并式：同资源重复注册以最后一次为准，不整表替换他人规则）。
     *
     * @param resource          Sentinel 资源名
     * @param errorRatio        异常比例阈值（0~1，02 §7 冻结 0.5）
     * @param statIntervalMs    统计窗口毫秒
     * @param minRequestAmount  最小请求数（防冷启动误熔断）
     * @param recoverSeconds    恢复窗口秒（OPEN→HALF_OPEN）
     */
    public synchronized void registerRule(String resource, double errorRatio, int statIntervalMs,
                                          int minRequestAmount, int recoverSeconds) {
        DegradeRule rule = new DegradeRule(resource)
                .setGrade(RuleConstant.DEGRADE_GRADE_EXCEPTION_RATIO)
                .setCount(errorRatio)
                .setStatIntervalMs(statIntervalMs)
                .setMinRequestAmount(minRequestAmount)
                .setTimeWindow(recoverSeconds);
        List<DegradeRule> merged = new ArrayList<>();
        for (DegradeRule existing : DegradeRuleManager.getRules()) {
            if (!resource.equals(existing.getResource())) {
                merged.add(existing);
            }
        }
        merged.add(rule);
        DegradeRuleManager.loadRules(merged);
        log.info("[Breaker] 熔断规则已注册 resource={}, errorRatio={}, statIntervalMs={}, minReq={}, recover={}s",
                resource, errorRatio, statIntervalMs, minRequestAmount, recoverSeconds);
    }

    /**
     * 受熔断保护执行：资源被熔断（含半开探测拒绝）→ 抛 {@link UpstreamException}
     * （调用方映射 A5201）；业务异常经 {@code Tracer.trace} 显式计入异常统计
     * （sentinel-core 的 SphU 直用模式不自动计数）；{@link ClientAbortedException}
     * 为客户端主动中断（取消上游），不计入上游失败。
     */
    public <T> T execute(String resource, Supplier<T> call) {
        try (Entry entry = SphU.entry(resource)) {
            try {
                return call.get();
            } catch (ClientAbortedException e) {
                throw e;
            } catch (RuntimeException e) {
                Tracer.trace(e);
                throw e;
            }
        } catch (BlockException e) {
            log.warn("[Breaker] 上游熔断命中 resource={}（异常比例超阈或半开探测拒绝）", resource);
            throw new UpstreamException("AI 上游熔断中（Sentinel degrade）", e);
        }
    }
}
