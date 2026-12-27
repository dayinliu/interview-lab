package com.interviewlab.bank.tracelab;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * bank 侧 trace-lab 开关属性（M0-2，docs/08 §2.4 三重限制之一）：
 * <ul>
 *   <li>{@code interviewlab.trace-lab.enabled=true}：内部探针 Bean 总开关
 *       （与 @Profile("trace-lab") 构成<b>双重门禁</b>）；</li>
 *   <li>{@code interviewlab.trace-lab.fault-enabled=true}：非 normal 故障场景单独放行。</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "interviewlab.trace-lab")
public class BankTraceLabProperties {

    /** 内部探针 Bean 总开关（默认 false：默认构建零探针 Bean）。 */
    private boolean enabled = false;

    /** 故障场景（error/timeout）放行开关（默认 false）。 */
    private boolean faultEnabled = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isFaultEnabled() {
        return faultEnabled;
    }

    public void setFaultEnabled(boolean faultEnabled) {
        this.faultEnabled = faultEnabled;
    }
}
