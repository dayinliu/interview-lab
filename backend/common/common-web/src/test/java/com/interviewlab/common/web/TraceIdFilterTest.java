package com.interviewlab.common.web;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** TraceIdFilter：透传/生成 32 位 hex、MDC 写入与 finally 清理（含异常路径）。 */
class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @Test
    void should_generate_32_hex_trace_id_when_header_missing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> inChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> inChain.set(MDC.get("traceId")));

        String traceId = inChain.get();
        assertThat(traceId).matches("[0-9a-f]{32}");
        assertThat(response.getHeader(TraceIdFilter.HEADER)).isEqualTo(traceId);
        assertThat(MDC.get("traceId")).as("请求结束后 MDC 必须清理").isNull();
    }

    @Test
    void should_pass_through_valid_incoming_trace_id() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        String incoming = "0123456789abcdef0123456789abcdef";
        request.addHeader(TraceIdFilter.HEADER, incoming);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> inChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> inChain.set(MDC.get("traceId")));

        assertThat(inChain.get()).isEqualTo(incoming);
        assertThat(response.getHeader(TraceIdFilter.HEADER)).isEqualTo(incoming);
    }

    @Test
    void should_reject_invalid_incoming_trace_id_and_regenerate() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader(TraceIdFilter.HEADER, "fake-trace-id-999");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> inChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> inChain.set(MDC.get("traceId")));

        assertThat(inChain.get()).isNotEqualTo("fake-trace-id-999").matches("[0-9a-f]{32}");
    }

    /** 异常路径：finally 仍必须清理 MDC（线程池复用泄漏防线）。 */
    @Test
    void should_clear_mdc_even_when_downstream_throws() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            assertThat(MDC.get("traceId")).isNotNull();
            throw new ServletException("boom");
        })).isInstanceOf(ServletException.class);

        assertThat(MDC.get("traceId")).as("异常路径也必须清理 MDC").isNull();
        assertThat(response.getHeader(TraceIdFilter.HEADER)).as("响应头已先写入").isNotNull();
    }
}
