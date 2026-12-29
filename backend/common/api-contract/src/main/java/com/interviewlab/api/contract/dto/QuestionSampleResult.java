package com.interviewlab.api.contract.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.interviewlab.common.web.ErrorCode;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * B32 随机抽样专用响应（05 §5.4.2 B32「不足时返回全部并附 short=true」的实现载体）：
 *
 * <ul>
 *   <li>envelope 形制与 {@link com.interviewlab.common.web.Result} 同构（code/message/data/traceId/timestamp），
 *       其中 {@code data} 仍为题目快照数组——旧客户端零改动兼容；</li>
 *   <li>专用顶层扩展字段 {@code short}（布尔，恒存在含空结果）：
 *       {@code true = 命中数少于请求数（不足，返回全部）}，调用方（svc-exam 组卷）无需再按
 *       {@code len<count} 自行推断；</li>
 *   <li>仅 B32 使用本类型；B31/B33/B34 维持标准 {@code Result} 信封不变。</li>
 * </ul>
 */
public final class QuestionSampleResult {

    /** 与 Result 同款东八区 ISO-8601 输出格式。 */
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private final Object code;
    private final String message;
    private final List<QuestionSnapDTO> data;
    /** JSON 键名 {@code short}（Java 标识符避开关键字，经 @JsonProperty 映射）。 */
    private final boolean shortResult;
    private final String traceId;
    private final String timestamp;

    @JsonCreator
    private QuestionSampleResult(@JsonProperty("code") Object code,
                                 @JsonProperty("message") String message,
                                 @JsonProperty("data") List<QuestionSnapDTO> data,
                                 @JsonProperty("short") boolean shortResult,
                                 @JsonProperty("traceId") String traceId,
                                 @JsonProperty("timestamp") String timestamp) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.shortResult = shortResult;
        this.traceId = traceId;
        this.timestamp = timestamp;
    }

    /** 成功响应：data 保持数组；short=true 表示命中不足（含空结果）。 */
    public static QuestionSampleResult ok(List<QuestionSnapDTO> data, boolean shortResult) {
        return new QuestionSampleResult(0, "ok", data == null ? List.of() : data, shortResult,
                com.interviewlab.common.web.Result.currentTraceId(), now());
    }

    /** 降级/失败响应（与 Result.fail 同构，G5301 等）。 */
    public static QuestionSampleResult fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.getDefaultMessage());
    }

    public static QuestionSampleResult fail(ErrorCode errorCode, String message) {
        return new QuestionSampleResult(errorCode.getCode(), message, null, false,
                com.interviewlab.common.web.Result.currentTraceId(), now());
    }

    private static String now() {
        return OffsetDateTime.now(ZoneOffset.ofHours(8)).format(TIMESTAMP_FORMAT);
    }

    public Object getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public List<QuestionSnapDTO> getData() {
        return data;
    }

    /** JSON 键 {@code short}：不足标志（恒输出布尔，空结果亦为 true）。 */
    @JsonProperty("short")
    public boolean isShort() {
        return shortResult;
    }

    public String getTraceId() {
        return traceId;
    }

    public String getTimestamp() {
        return timestamp;
    }

    /** 判定成功（与 Result.isSuccess 同语义；仅内存判定用）。 */
    public boolean isSuccess() {
        return Integer.valueOf(0).equals(code);
    }

    @Override
    public String toString() {
        return "QuestionSampleResult{code=" + code + ", message=" + message + ", data=" + data
                + ", short=" + shortResult + ", traceId=" + traceId + ", timestamp=" + timestamp + '}';
    }
}
