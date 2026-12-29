package com.interviewlab.ai.support;

import com.interviewlab.ai.controller.StreamSink;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * L1 测试用 SSE 收集出口：按序记录事件（delta/done/error），断言
 * 05 §3 事件序列（delta*→done / error 随后关流）。
 */
public class CollectingSink implements StreamSink {

    /** 事件序列（"delta"/"done"/"error"），与 payloads 一一对应。 */
    public final List<String> events = new ArrayList<>();
    public final List<String> deltas = new ArrayList<>();
    public final List<Object> payloads = new ArrayList<>();
    public String errorCode;
    public String errorMessage;
    public Object donePayload;
    public boolean completed;

    @Override
    public void sendDelta(String text) {
        events.add("delta");
        deltas.add(text);
        payloads.add(text);
    }

    @Override
    public void sendDone(Object payload) {
        events.add("done");
        payloads.add(payload);
        donePayload = payload;
    }

    @Override
    public void sendError(String code, String message) {
        events.add("error");
        payloads.add(message);
        this.errorCode = code;
        this.errorMessage = message;
    }

    @Override
    public void complete() {
        completed = true;
    }

    @Override
    public boolean deltaSent() {
        return !deltas.isEmpty();
    }

    /** 聚合 delta 文本。 */
    public String aggregated() {
        StringBuilder builder = new StringBuilder();
        for (String delta : deltas) {
            builder.append(delta);
        }
        return builder.toString();
    }

    /** done/error 载荷转 map（record → Jackson 或 toString 断言用）。 */
    public Map<String, Object> lastPayloadMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("payload", payloads.isEmpty() ? null : payloads.get(payloads.size() - 1));
        return map;
    }
}
