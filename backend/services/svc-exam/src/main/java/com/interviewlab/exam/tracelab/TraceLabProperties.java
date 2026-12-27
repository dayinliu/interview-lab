package com.interviewlab.exam.tracelab;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * trace-lab 开关属性（M0-2，docs/08 §2.4 三重限制之一）：
 * <ul>
 *   <li>{@code interviewlab.trace-lab.enabled=true}：探针 Bean 总开关（与 @Profile("trace-lab")
 *       构成<b>双重门禁</b>，默认配置/生产运行完全不加载任何探针 Bean 或路由）；</li>
 *   <li>{@code interviewlab.trace-lab.fault-enabled=true}：非 normal 故障场景单独放行
 *       （默认 false——未显式启用时 error/timeout/async 一律受控拒绝）。</li>
 * </ul>
 * 仅在本地 application-trace-lab.yml 中置 true；默认配置/生产 profile 无此属性。
 */
@ConfigurationProperties(prefix = "interviewlab.trace-lab")
public class TraceLabProperties {

    /** 探针 Bean 总开关（默认 false：默认构建零探针 Bean）。 */
    private boolean enabled = false;

    /** 故障场景（error/timeout/async）放行开关（默认 false）。 */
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
