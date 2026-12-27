package com.interviewlab.bank.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;

/**
 * bank 侧 trace-lab 固定场景枚举（M0-2，docs/08 §3/§4）：
 * <b>仅接受白名单枚举值</b> normal/error/timeout——拒绝任何任意延迟/目标/SQL/参数
 * （08 §4 红线：故障只接受本地固定枚举，由启动配置选定）。
 */
public enum BankProbeScenarios {

    /** 无条件依次执行两次真实只读操作：JDBC SELECT 1 + Redis GET m02:probe:sentinel。 */
    NORMAL("normal"),

    /** 抛固定无敏感文本的受控业务异常（B3101 → 404，经全局异常处理器）。 */
    ERROR("error"),

    /** 固定 Thread.sleep(1500)（响应中断及时退出）——触发 exam 侧 500ms 读超时。 */
    TIMEOUT("timeout");

    private final String value;

    BankProbeScenarios(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    /** 严格解析：非白名单值（含 null/空）一律 G0101 受控拒绝。 */
    public static BankProbeScenarios parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.G0101);
        }
        for (BankProbeScenarios s : values()) {
            if (s.value.equals(raw)) {
                return s;
            }
        }
        throw new BizException(ErrorCode.G0101);
    }
}
