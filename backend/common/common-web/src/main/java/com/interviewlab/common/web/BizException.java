package com.interviewlab.common.web;

import java.util.Objects;

/**
 * 业务异常：只允许携带 {@link ErrorCode} 注册码（错误码注册制，03 §3.2）。
 * HTTP 状态码由 ErrorCode 绑定（03 §3.3 语义映射），禁止 200 假成功。
 *
 * <p>限流类（x51x）错误可携带 {@code retryAfterSeconds}，经 GlobalExceptionHandler
 * 统一追加 {@code Retry-After} 响应头（rev-arch R1 F-ARCH-02b，与网关 Sentinel
 * 429 响应头语义对齐）；未携带时限流码默认 60 秒。</p>
 */
public class BizException extends RuntimeException {

    private final ErrorCode errorCode;

    /** 建议客户端重试等待秒数（可选；仅限流类 x51x 码会写入 Retry-After 响应头）。 */
    private final Long retryAfterSeconds;

    public BizException(ErrorCode errorCode) {
        super(Objects.requireNonNull(errorCode, "errorCode 不得为 null（错误码注册制）").getDefaultMessage());
        this.errorCode = errorCode;
        this.retryAfterSeconds = null;
    }

    /** 允许覆盖默认消息（不得违反注册表语义）。 */
    public BizException(ErrorCode errorCode, String message) {
        super(Objects.requireNonNull(message, "message 不得为 null，空消息请用 ErrorCode 默认值"));
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode 不得为 null（错误码注册制）");
        this.retryAfterSeconds = null;
    }

    /** 携带 Retry-After 秒数（限流类 x51x 码专用，如固定窗口剩余秒数）。 */
    public BizException(ErrorCode errorCode, String message, long retryAfterSeconds) {
        super(Objects.requireNonNull(message, "message 不得为 null，空消息请用 ErrorCode 默认值"));
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode 不得为 null（错误码注册制）");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    /** 显式指定的重试等待秒数；未指定返回 null（调用方按码取默认值）。 */
    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
