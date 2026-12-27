package com.interviewlab.exam.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;

/**
 * trace-lab 固定场景枚举（M0-2，docs/08 §4 故障矩阵）：
 * <b>仅接受白名单枚举值</b>——拒绝任何任意延迟/目标/SQL/参数（08 §4 红线：
 * 故障只接受本地固定枚举，由启动配置选定）。
 */
public enum TraceLabScenarios {

    /** 同步调 ProbeBankClient → svc-bank /internal/bank/_trace/probe（正常链路）。 */
    NORMAL("normal"),

    /** bank 触发固定受控业务异常，验证异常处理器 HTTP/业务码与显式错误 span。 */
    ERROR("error"),

    /** bank 固定 1500ms 延迟触发 500ms 读超时，exam 捕获并返回降级码。 */
    TIMEOUT("timeout"),

    /** 有界专用线程池内 CallableWrapper 单次包装执行同一 Feign 调用（跨线程同 Trace）。 */
    ASYNC("async");

    private final String value;

    TraceLabScenarios(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    /** 严格解析：非白名单值（含 null/空/大小写不匹配）一律 G0101 受控拒绝。 */
    public static TraceLabScenarios parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.G0101);
        }
        for (TraceLabScenarios s : values()) {
            if (s.value.equals(raw)) {
                return s;
            }
        }
        throw new BizException(ErrorCode.G0101);
    }
}
