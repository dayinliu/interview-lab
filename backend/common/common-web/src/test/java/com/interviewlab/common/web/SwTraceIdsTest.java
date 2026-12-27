package com.interviewlab.common.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SwTraceIds 规整规则（08 §4）：未挂 Agent（本测试环境恒如此）时 toolkit 返回
 * {@code Ignored_Trace} 等占位——统一规整为 {@code "-"}，绝不用请求号冒充。
 */
class SwTraceIdsTest {

    @Test
    void normalize_should_map_all_no_agent_placeholders_to_dash() {
        assertThat(SwTraceIds.normalize(null)).isEqualTo("-");
        assertThat(SwTraceIds.normalize("")).isEqualTo("-");
        assertThat(SwTraceIds.normalize("   ")).isEqualTo("-");
        assertThat(SwTraceIds.normalize("-")).isEqualTo("-");
        assertThat(SwTraceIds.normalize("Ignored_Trace")).isEqualTo("-");
        assertThat(SwTraceIds.normalize("ignored_trace")).isEqualTo("-");
        assertThat(SwTraceIds.normalize("N/A")).isEqualTo("-");
        assertThat(SwTraceIds.normalize("n/a")).isEqualTo("-");
        assertThat(SwTraceIds.normalize(" Ignored_Trace ")).isEqualTo("-");
    }

    @Test
    void normalize_should_keep_real_trace_id_unchanged() {
        assertThat(SwTraceIds.normalize("a1b2c3d4e5f60718293a4b5c6d7e8f90"))
                .isEqualTo("a1b2c3d4e5f60718293a4b5c6d7e8f90");
        assertThat(SwTraceIds.normalize(" abc ")).isEqualTo("abc");
    }

    /** 未挂 Agent 的当前读取恒为 "-"（与请求号键无关）。 */
    @Test
    void current_without_agent_is_dash_and_never_request_id() {
        String current = SwTraceIds.current();
        assertThat(current).isEqualTo("-");
    }

    @Test
    void mdc_key_is_independent_from_request_id_key() {
        assertThat(SwTraceIds.MDC_SW_TRACE_ID).isEqualTo("swTraceId")
                .isNotEqualTo(TraceIdFilter.MDC_TRACE_ID);
    }
}
