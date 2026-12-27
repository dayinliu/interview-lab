package com.interviewlab.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.UnsupportedEncodingException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * internal 边界（02 §6）：携带外网转发特征的 /internal 请求必须 403 O2101 拒绝；
 * 正常服务间 Feign（无特征头）放行；非 internal 路径不受影响。
 */
class InternalAccessFilterTest {

    private final InternalAccessFilter filter = new InternalAccessFilter();

    @Test
    void should_reject_internal_with_forwarded_for_header_as_403_o2101() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/user/stats/summary");
        request.addHeader("X-Forwarded-For", "203.0.113.9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertThat(chained.get()).as("带外网特征不得进入下游").isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("O2101");
        assertThat(response.getContentType()).contains("application/json");
    }

    @Test
    void should_reject_internal_with_gateway_external_marker() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/ops/audit");
        request.addHeader("X-Gateway-External", "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertThat(chained.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void should_allow_internal_call_without_external_markers() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/bank/questions/batch");
        request.addHeader("ids", "1,2,3");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertThat(chained.get()).as("正常服务间直连必须放行").isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void should_not_interfere_with_external_paths() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/bank/questions/1");
        request.addHeader("X-Forwarded-For", "203.0.113.9"); // 业务路径允许出现（真实经网关流量）
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertThat(chained.get()).isTrue();
    }

    @Test
    void should_reject_forwarded_host_and_proto_markers_too() throws Exception {
        for (String header : new String[]{"X-Forwarded-Host", "X-Forwarded-Proto"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/user/users/batch");
            request.addHeader(header, "attacker.example.com");
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean chained = new AtomicBoolean(false);

            filter.doFilter(request, response, (req, res) -> chained.set(true));

            assertThat(chained.get()).as(header).isFalse();
            assertThat(response.getStatus()).as(header).isEqualTo(403);
        }
    }

    // ==================== rev-sec R1：原始 URI 危险序列护栏 + 无尾斜杠匹配 ====================

    /** // 前缀变形（容器规范化后即 /internal）必须拒绝。 */
    @Test
    void should_reject_double_slash_internal_bypass_as_403_o2101() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "//internal/user/stats/summary");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertThat(chained.get()).as("//internal 绝不进入下游").isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("O2101");
    }

    /** % 编码变形（%69nternal 解码后即 internal）必须拒绝。 */
    @Test
    void should_reject_percent_encoded_internal_bypass_as_403_o2101() throws Exception {
        for (String uri : new String[]{"/%69nternal/user/stats/summary", "/internal/%2fuser/stats"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean chained = new AtomicBoolean(false);

            filter.doFilter(request, response, (req, res) -> chained.set(true));

            assertThat(chained.get()).as(uri + " 绝不进入下游").isFalse();
            assertThat(response.getStatus()).as(uri).isEqualTo(403);
        }
    }

    /** 点段/分号/反斜杠变形同样拒绝。 */
    @Test
    void should_reject_dot_segment_and_semicolon_bypass_as_403_o2101() throws Exception {
        for (String uri : new String[]{"/./internal/user/stats", "/internal/../internal/user/stats",
                "/internal;x=1/user/stats", "/internal\\user\\stats"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean chained = new AtomicBoolean(false);

            filter.doFilter(request, response, (req, res) -> chained.set(true));

            assertThat(chained.get()).as(uri + " 绝不进入下游").isFalse();
            assertThat(response.getStatus()).as(uri).isEqualTo(403);
        }
    }

    /** 无尾斜杠的精确 /internal 也在边界内：携带外网特征头 → 403。 */
    @Test
    void should_reject_exact_internal_path_without_trailing_slash_with_external_marker() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal");
        request.addHeader("X-Forwarded-For", "203.0.113.9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertThat(chained.get()).as("/internal（无尾斜杠）也在边界内").isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    /** 非危险序列的正常业务路径不受护栏影响。 */
    @Test
    void should_not_interfere_with_clean_paths_via_guard() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/bank/questions/1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertThat(chained.get()).isTrue();
    }
}
