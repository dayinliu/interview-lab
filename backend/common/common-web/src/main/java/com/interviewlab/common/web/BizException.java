package com.interviewlab.common.web;

import java.util.Objects;

/**
 * 业务异常：只允许携带 {@link ErrorCode} 注册码（错误码注册制，03 §3.2）。
 * HTTP 状态码由 ErrorCode 绑定（03 §3.3 语义映射），禁止 200 假成功。
 */
public class BizException extends RuntimeException {

    private final ErrorCode errorCode;

    public BizException(ErrorCode errorCode) {
        super(Objects.requireNonNull(errorCode, "errorCode 不得为 null（错误码注册制）").getDefaultMessage());
        this.errorCode = errorCode;
    }

    /** 允许覆盖默认消息（不得违反注册表语义）。 */
    public BizException(ErrorCode errorCode, String message) {
        super(Objects.requireNonNull(message, "message 不得为 null，空消息请用 ErrorCode 默认值"));
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode 不得为 null（错误码注册制）");
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
