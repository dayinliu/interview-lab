package com.interviewlab.common.web;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.MDC;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 统一响应 envelope（03 §3.1，冻结）：
 * <pre>
 * 成功（HTTP 2xx）：{ "code": 0, "message": "ok", "data": {...}, "traceId": "...", "timestamp": "..." }
 * 失败（HTTP 4xx/5xx）：{ "code": "B1102", "message": "...", "data": null, ... }
 * </pre>
 * 成功码恒为数字 0，失败码为 {@link ErrorCode#getCode()} 字符串（字段类型 Object 以保持契约）。
 * HTTP 状态码永远语义化，禁止 200 假成功。
 */
public class Result<T> {

    /** 成功码（数字 0）。 */
    public static final int SUCCESS_CODE = 0;

    /** 东八区 ISO-8601 输出格式：2026-12-27T12:00:00+08:00。 */
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private final Object code;
    private final String message;
    private final T data;
    private final String traceId;
    private final String timestamp;

    /**
     * 全参构造（rev-qual R1 Blocking：@JsonCreator + @JsonProperty 逐字段绑定）——
     * 保证 envelope JSON 可被 Jackson 泛型反序列化（{@code TypeReference<Result<T>>}），
     * 且冻结 5 字段（code/message/data/traceId/timestamp）之外绝无 {@code success} 布尔键。
     */
    @JsonCreator
    private Result(@JsonProperty("code") Object code,
                   @JsonProperty("message") String message,
                   @JsonProperty("data") T data,
                   @JsonProperty("traceId") String traceId,
                   @JsonProperty("timestamp") String timestamp) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.traceId = traceId;
        this.timestamp = timestamp;
    }

    private static String now() {
        return OffsetDateTime.now(ZoneOffset.ofHours(8)).format(TIMESTAMP_FORMAT);
    }

    // ---- 成功 ----

    public static <T> Result<T> ok(T data) {
        return new Result<>(SUCCESS_CODE, "ok", data, currentTraceId(), now());
    }

    public static Result<Void> ok() {
        return ok(null);
    }

    public static <T> Result<T> ok(T data, String traceId) {
        return new Result<>(SUCCESS_CODE, "ok", data, traceId != null ? traceId : currentTraceId(), now());
    }

    // ---- 失败 ----

    public static <T> Result<T> fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.getDefaultMessage());
    }

    public static <T> Result<T> fail(ErrorCode errorCode, String message) {
        return new Result<>(errorCode.getCode(), message, null, currentTraceId(), now());
    }

    /** 失败并携带 data（如 G0101 的字段错误数组）。 */
    public static <T> Result<T> fail(ErrorCode errorCode, T data) {
        return new Result<>(errorCode.getCode(), errorCode.getDefaultMessage(), data, currentTraceId(), now());
    }

    public static <T> Result<T> fail(ErrorCode errorCode, String message, T data) {
        return new Result<>(errorCode.getCode(), message, data, currentTraceId(), now());
    }

    /** traceId 优先取显式传入，否则取 MDC。 */
    public static <T> Result<T> fail(ErrorCode errorCode, String message, T data, String traceId) {
        return new Result<>(errorCode.getCode(), message, data,
                traceId != null ? traceId : currentTraceId(), now());
    }

    /** 从 MDC 取 traceId（无则 null）。 */
    public static String currentTraceId() {
        return MDC.get("traceId");
    }

    // ---- getters（Jackson 按 getter 序列化，与 03 §3.1 字段名一致） ----

    public Object getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public T getData() {
        return data;
    }

    public String getTraceId() {
        return traceId;
    }

    public String getTimestamp() {
        return timestamp;
    }

    /** 判定成功（仅内存判定用；@JsonIgnore 防止污染冻结的 5 字段信封）。 */
    @JsonIgnore
    public boolean isSuccess() {
        return Integer.valueOf(SUCCESS_CODE).equals(code);
    }

    @Override
    public String toString() {
        return "Result{code=" + code + ", message=" + message + ", data=" + data
                + ", traceId=" + traceId + ", timestamp=" + timestamp + '}';
    }
}
