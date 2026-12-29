package com.interviewlab.bank.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/**
 * JSON 工具（follow_ups/related_ids/error_report/qc_issue.detail 列读写）。
 * 静态单例 ObjectMapper：解析宽容（未知字段忽略），写出紧凑。
 */
public final class JsonUtil {

    public static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private JsonUtil() {
    }

    public static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    public static JsonNode read(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 解析失败", e);
        }
    }

    /** follow_ups 列 → VO 列表（空/坏数据容忍返回空列表）。 */
    public static List<Map<String, String>> readFollowUps(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return MAPPER.readValue(json,
                    MAPPER.getTypeFactory().constructParametricType(List.class, Map.class));
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    /** related_ids 列 → id 列表。 */
    public static List<Long> readLongArray(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            long[] arr = MAPPER.readValue(json, long[].class);
            java.util.List<Long> out = new java.util.ArrayList<>(arr.length);
            for (long v : arr) {
                out.add(v);
            }
            return out;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }
}
