package com.interviewlab.api.contract.fallback;

import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;

/**
 * internal Feign 降级基座（02 §6）：fallback 记 WARN 日志，
 * 返回降级标记（503 G5301 envelope，服务降级/不可用语义，03 §3.4）。
 * 调用方拿到 fail(G5301) 后按各自策略兜底（空聚合/本地快照/页面降级）。
 */
public abstract class AbstractInternalClientFallbackFactory<T> implements org.springframework.cloud.openfeign.FallbackFactory<T> {

    protected static <R> Result<R> degraded(Logger log, String operation, Throwable cause) {
        log.warn("[Feign 降级] op={}, cause={}", operation,
                cause != null ? cause.getClass().getSimpleName() + ": " + cause.getMessage() : "unknown");
        return Result.fail(ErrorCode.G5301);
    }
}
