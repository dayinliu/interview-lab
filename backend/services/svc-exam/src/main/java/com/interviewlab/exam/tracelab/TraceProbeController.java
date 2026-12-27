package com.interviewlab.exam.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import com.interviewlab.common.web.SwTraceIds;
import feign.FeignException;
import org.apache.skywalking.apm.toolkit.trace.ActiveSpan;
import org.apache.skywalking.apm.toolkit.trace.Trace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * trace-lab 探针入口（M0-2，docs/08 §3/§4，AC3/AC4/AC7）：
 * {@code GET /_trace/probe?scenario=...}——经网关 {@code /api/exam/_trace/probe} 访问，
 * <b>仍由网关完成原 JWT 校验</b>（严禁放宽白名单）。
 *
 * <p>双重门禁（@Profile + @ConditionalOnProperty）下才装配；场景仅接受白名单枚举，
 * 非 normal 场景还需 {@code interviewlab.trace-lab.fault-enabled=true}（默认拒绝）。
 * 降级统一返回语义化 HTTP 503 + 注册码 G5301（禁止 200 假成功）；错误 span 用
 * {@code ActiveSpan.error/tag} 显式标记（toolkit no-op 安全，无 Agent 时零副作用）。</p>
 */
@RestController
@Profile("trace-lab")
@ConditionalOnProperty(prefix = "interviewlab.trace-lab", name = "enabled", havingValue = "true")
@RequestMapping("/_trace")
public class TraceProbeController {

    private static final Logger log = LoggerFactory.getLogger(TraceProbeController.class);

    /** async 场景限时等待结果上限（秒）——超时即取消任务并降级。 */
    static final long ASYNC_WAIT_SECONDS = 3;

    private final ProbeBankClient probeBankClient;
    private final TraceLabProperties properties;
    private final ThreadPoolExecutor asyncExecutor;

    public TraceProbeController(ProbeBankClient probeBankClient,
                                TraceLabProperties properties,
                                ThreadPoolExecutor asyncExecutor) {
        this.probeBankClient = probeBankClient;
        this.properties = properties;
        this.asyncExecutor = asyncExecutor;
    }

    @GetMapping("/probe")
    public ResponseEntity<Result<Map<String, Object>>> probe(
            @RequestParam(name = "scenario", defaultValue = "normal") String scenario) {
        // 严格白名单：拒绝任何任意参数（非法值 → 400 G0101 经全局异常处理器）
        TraceLabScenarios parsed = TraceLabScenarios.parse(scenario);
        // 故障注入单独放行：未显式启用 fault-enabled 时，非 normal 一律受控拒绝
        if (parsed != TraceLabScenarios.NORMAL && !properties.isFaultEnabled()) {
            throw new BizException(ErrorCode.G0101);
        }
        log.info("op=GET /_trace/probe scenario={}", parsed.value());
        return switch (parsed) {
            case NORMAL -> ResponseEntity.ok(Result.ok(executeCall(
                    TraceLabScenarios.NORMAL.value(), TraceLabScenarios.NORMAL.value())));
            case ERROR -> errorScenario();
            case TIMEOUT -> timeoutScenario();
            case ASYNC -> asyncScenario();
        };
    }

    // ===== normal：同步经 ProbeBankClient 调 bank（父子引用连续，仅透传合法请求号）=====

    private Map<String, Object> executeCall(String bankScenario, String reportedScenario) {
        return wrapResponse(reportedScenario, probeBankClient.probe(bankScenario));
    }

    private Map<String, Object> wrapResponse(String reportedScenario, Result<Map<String, Object>> bankResult) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("scenario", reportedScenario);
        data.put("swTraceId", SwTraceIds.current());
        data.put("bank", bankResult);
        return data;
    }

    // ===== error：bank 固定受控业务异常 → 显式错误 span + 503 G5301 =====

    private ResponseEntity<Result<Map<String, Object>>> errorScenario() {
        Result<Map<String, Object>> bankResult;
        try {
            bankResult = probeBankClient.probe(TraceLabScenarios.ERROR.value());
        } catch (FeignException e) {
            // 固定标记文本（异常细节/上游报文不落 span 标签——AC7 脱敏红线）
            markErrorSpan("bank-controlled-biz-error:" + e.status());
            return degrade();
        }
        return ResponseEntity.ok(Result.ok(wrapResponse(TraceLabScenarios.ERROR.value(), bankResult)));
    }

    // ===== timeout：bank 固定 1500ms → 500ms 读超时 → 独立降级 span + 503 G5301 =====

    private ResponseEntity<Result<Map<String, Object>>> timeoutScenario() {
        Result<Map<String, Object>> bankResult;
        try {
            bankResult = probeBankClient.probe(TraceLabScenarios.TIMEOUT.value());
        } catch (FeignException e) {
            // NEVER_RETRY：超时绝不重试；记录独立降级 span 后明确返回降级码
            markFallbackSpan("bank-read-timeout");
            return degrade();
        }
        return ResponseEntity.ok(Result.ok(wrapResponse(TraceLabScenarios.TIMEOUT.value(), bankResult)));
    }

    // ===== async：有界专用线程池 + CallableWrapper 单次包装，跨线程同 Trace =====

    private ResponseEntity<Result<Map<String, Object>>> asyncScenario() {
        // 显式传递请求号上下文：提交前快照父线程 MDC（含 traceId/swTraceId）
        Map<String, String> parentMdc = MDC.getCopyOfContextMap();
        Future<Map<String, Object>> future;
        try {
            future = asyncExecutor.submit(TraceLabProbeConfig.wrapForTrace(() -> {
                // 保存池线程旧 MDC（线程复用防串号），装入父上下文，finally 恢复
                Map<String, String> previous = MDC.getCopyOfContextMap();
                try {
                    if (parentMdc != null) {
                        MDC.setContextMap(parentMdc);
                    } else {
                        MDC.clear();
                    }
                    return asyncCall();
                } finally {
                    if (previous != null) {
                        MDC.setContextMap(previous);
                    } else {
                        MDC.clear();
                    }
                }
            }));
        } catch (RejectedExecutionException e) {
            // 拒绝策略：快速返回受控失败（503 G5301）
            markFallbackSpan("async-rejected");
            return degrade();
        }
        try {
            return ResponseEntity.ok(Result.ok(future.get(ASYNC_WAIT_SECONDS, TimeUnit.SECONDS)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            markFallbackSpan("async-interrupted");
            return degrade();
        } catch (TimeoutException e) {
            future.cancel(true);
            markFallbackSpan("async-wait-timeout");
            return degrade();
        } catch (ExecutionException e) {
            markErrorSpan("async-exec-failed");
            return degrade();
        }
    }

    /** 池线程内执行同一 Feign 调用（@Trace 局部 span：跨线程 span 归属同一 Trace）。 */
    @Trace(operationName = "trace-lab/exam-async-feign")
    private Map<String, Object> asyncCall() {
        return executeCall(TraceLabScenarios.NORMAL.value(), TraceLabScenarios.ASYNC.value());
    }

    // ===== 显式 span 标记（toolkit no-op 安全；仅固定文本，绝不记录异常细节/用户输入）=====

    @Trace(operationName = "trace-lab/exam-error-mark")
    void markErrorSpan(String fixedReason) {
        ActiveSpan.error(fixedReason);
    }

    @Trace(operationName = "trace-lab/exam-fallback")
    void markFallbackSpan(String fixedReason) {
        ActiveSpan.tag("degrade.reason", fixedReason);
    }

    /** 统一降级出口：HTTP 503 + 注册码 G5301（服务繁忙/降级，03 §3.4）。 */
    private ResponseEntity<Result<Map<String, Object>>> degrade() {
        return ResponseEntity.status(ErrorCode.G5301.getHttpStatus())
                .body(Result.fail(ErrorCode.G5301));
    }
}
