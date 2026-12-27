package com.interviewlab.common.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** L1 必测（06 §2）：envelope 序列化 + traceId（MDC/显式）+ 时间戳（ISO-8601 +08:00）。 */
class ResultTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void cleanMdc() {
        MDC.remove("traceId");
    }

    @Test
    void should_serialize_ok_envelope_with_numeric_zero_code() throws Exception {
        Result<String> r = Result.ok("hello");
        assertThat(r.getCode()).isEqualTo(0);
        assertThat(r.getMessage()).isEqualTo("ok");
        assertThat(r.getData()).isEqualTo("hello");
        assertThat(r.isSuccess()).isTrue();

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(r));
        assertThat(json.get("code").asInt()).isEqualTo(0);
        assertThat(json.get("message").asText()).isEqualTo("ok");
        assertThat(json.get("data").asText()).isEqualTo("hello");
        assertThat(json.has("traceId")).isTrue();
    }

    @Test
    void should_serialize_fail_envelope_with_registered_string_code() throws Exception {
        Result<Void> r = Result.fail(ErrorCode.B1102);
        assertThat(r.getCode()).isEqualTo("B1102");
        assertThat(r.getMessage()).isEqualTo("难度参数不合法");
        assertThat(r.getData()).isNull();
        assertThat(r.isSuccess()).isFalse();

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(r));
        assertThat(json.get("code").asText()).isEqualTo("B1102");
        assertThat(json.get("data").isNull()).isTrue();
    }

    /** G0101 参数校验失败：data 携带字段错误数组（03 §3.1 示例）。 */
    @Test
    void should_carry_field_error_array_as_data_for_validation_failures() throws Exception {
        List<FieldErrorItem> errors = List.of(new FieldErrorItem("size", "最大 100"));
        Result<List<FieldErrorItem>> r = Result.fail(ErrorCode.G0101, ErrorCode.G0101.getDefaultMessage(), errors);

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(r));
        assertThat(json.get("code").asText()).isEqualTo("G0101");
        assertThat(json.get("data").isArray()).isTrue();
        assertThat(json.get("data").get(0).get("field").asText()).isEqualTo("size");
        assertThat(json.get("data").get(0).get("msg").asText()).isEqualTo("最大 100");
    }

    @Test
    void should_take_trace_id_from_mdc_when_present() {
        MDC.put("traceId", "8f3a1234c21");
        Result<Void> r = Result.ok();
        assertThat(r.getTraceId()).isEqualTo("8f3a1234c21");
    }

    @Test
    void should_prefer_explicit_trace_id_over_mdc() {
        MDC.put("traceId", "mdc-tid");
        Result<Void> r = Result.ok(null, "explicit-tid");
        assertThat(r.getTraceId()).isEqualTo("explicit-tid");
        Result<Void> f = Result.fail(ErrorCode.G0201, "msg", null, "fail-tid");
        assertThat(f.getTraceId()).isEqualTo("fail-tid");
    }

    @Test
    void should_format_timestamp_as_iso8601_plus_08_00() {
        Result<Void> r = Result.ok();
        assertThat(r.getTimestamp()).matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\+08:00$");
    }

    @Test
    void should_allow_message_override_on_fail() {
        Result<Void> r = Result.fail(ErrorCode.G9901, "custom");
        assertThat(r.getMessage()).isEqualTo("custom");
        assertThat(r.getCode()).isEqualTo("G9901");
    }

    // ==================== rev-qual R1 Blocking：Jackson 反序列化往返 ====================

    /** 成功信封：泛型反序列化往返（TypeReference），data 按 T 绑定，isSuccess 判定不丢。 */
    @Test
    void should_deserialize_ok_envelope_round_trip_with_generic_type() throws Exception {
        Result<List<FieldErrorItem>> original =
                Result.ok(List.of(new FieldErrorItem("size", "最大 100")), "round-trip-tid");
        String json = objectMapper.writeValueAsString(original);

        Result<List<FieldErrorItem>> parsed = objectMapper.readValue(
                json, new com.fasterxml.jackson.core.type.TypeReference<Result<List<FieldErrorItem>>>() {
                });
        assertThat(parsed.isSuccess()).isTrue();
        assertThat(parsed.getCode()).isEqualTo(0);
        assertThat(parsed.getMessage()).isEqualTo("ok");
        assertThat(parsed.getTraceId()).isEqualTo("round-trip-tid");
        assertThat(parsed.getData()).hasSize(1);
        assertThat(parsed.getData().get(0).field()).isEqualTo("size");
        assertThat(parsed.getData().get(0).msg()).isEqualTo("最大 100");
    }

    /** 失败信封：字符串注册码 + null data 反序列化。 */
    @Test
    void should_deserialize_fail_envelope_with_registered_string_code() throws Exception {
        String json = "{\"code\":\"G0101\",\"message\":\"参数校验失败\",\"data\":null,"
                + "\"traceId\":\"t-abc\",\"timestamp\":\"2026-01-01T08:00:00+08:00\"}";
        Result<Object> parsed = objectMapper.readValue(json,
                new com.fasterxml.jackson.core.type.TypeReference<Result<Object>>() {
                });
        assertThat(parsed.isSuccess()).isFalse();
        assertThat(parsed.getCode()).isEqualTo("G0101");
        assertThat(parsed.getMessage()).isEqualTo("参数校验失败");
        assertThat(parsed.getData()).isNull();
        assertThat(parsed.getTraceId()).isEqualTo("t-abc");
        assertThat(parsed.getTimestamp()).isEqualTo("2026-01-01T08:00:00+08:00");
    }

    /** 冻结信封：序列化产物必须恰为 5 键，绝无 isSuccess 污染出的 "success" 布尔键。 */
    @Test
    void serialized_json_should_have_exactly_five_keys_without_success_flag() throws Exception {
        java.util.Set<String> okKeys = new java.util.LinkedHashSet<>();
        objectMapper.readTree(objectMapper.writeValueAsString(Result.ok("x")))
                .fieldNames().forEachRemaining(okKeys::add);
        assertThat(okKeys)
                .containsExactlyInAnyOrder("code", "message", "data", "traceId", "timestamp")
                .doesNotContain("success");

        java.util.Set<String> failKeys = new java.util.LinkedHashSet<>();
        objectMapper.readTree(objectMapper.writeValueAsString(Result.fail(ErrorCode.B1102)))
                .fieldNames().forEachRemaining(failKeys::add);
        assertThat(failKeys)
                .containsExactlyInAnyOrder("code", "message", "data", "traceId", "timestamp")
                .doesNotContain("success");
    }
}
