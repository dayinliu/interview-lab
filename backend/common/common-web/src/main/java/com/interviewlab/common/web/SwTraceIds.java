package com.interviewlab.common.web;

import org.apache.skywalking.apm.toolkit.trace.TraceContext;

/**
 * SkyWalking Trace ID（swTraceId）读取与规整（M0-2，docs/08-链路追踪设计.md §4）：
 *
 * <ul>
 *   <li>仅在<b>活动 span</b> 内经 {@code TraceContext.traceId()} 读取（挂 Agent 后由字节码增强接管）；</li>
 *   <li>未挂 Agent、无活动上下文或采样未生效时 toolkit 返回 {@code Ignored_Trace} /
 *       {@code N/A} 等——<b>统一规整为 {@code "-"}</b>；</li>
 *   <li><b>严禁</b>用 {@code X-Request-Id}（请求号）冒充 swTraceId——两者语义独立（08 §4），
 *       请求号语义由 {@link TraceIdFilter#MDC_TRACE_ID} 沿用不变。</li>
 * </ul>
 *
 * <p>toolkit 为纯轻量 API 依赖：未挂 Agent 时类内是 no-op 默认实现，不连 OAP、
 * 无网络副作用。读取包 {@code try/catch Throwable} 兜底——swTraceId 属辅助观测字段，
 * 任何异常（含类增强冲突）都不得阻断业务请求。</p>
 */
public final class SwTraceIds {

    /** MDC 键：SkyWalking Trace ID（与请求号 {@code traceId} 键严格独立）。 */
    public static final String MDC_SW_TRACE_ID = "swTraceId";

    /** 无有效 SW Trace ID 时的统一占位（日志 pattern 默认值与此一致）。 */
    public static final String ABSENT = "-";

    private SwTraceIds() {
    }

    /** 读当前活动 span 的 SW Trace ID 并规整；任何失败返回 {@code "-"}。 */
    public static String current() {
        try {
            return normalize(TraceContext.traceId());
        } catch (Throwable ignore) {
            // Agent 增强冲突/类缺失等：观测字段绝不阻断请求
            return ABSENT;
        }
    }

    /**
     * 规整规则：{@code null}/空白/{@code Ignored_Trace}/{@code N/A}/{@code "-"}（含大小写变体）
     * 一律归一为 {@code "-"}，其余原样返回。
     */
    public static String normalize(String swTraceId) {
        if (swTraceId == null || swTraceId.isBlank()) {
            return ABSENT;
        }
        String t = swTraceId.trim();
        if (ABSENT.equals(t)
                || "Ignored_Trace".equalsIgnoreCase(t)
                || "N/A".equalsIgnoreCase(t)
                || "ignored".equalsIgnoreCase(t)) {
            return ABSENT;
        }
        return t;
    }
}
