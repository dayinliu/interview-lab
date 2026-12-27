package com.interviewlab.common.security;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** UserContextFilter：透传头装配 + finally 清理（含异常路径与非法头容错）。 */
class UserContextFilterTest {

    private final UserContextFilter filter = new UserContextFilter();

    @Test
    void should_assemble_context_from_gateway_headers() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/learning/dashboard");
        request.addHeader("X-User-Id", "1001");
        request.addHeader("X-User-Name", "alice");
        request.addHeader("X-User-Role", "USER");
        AtomicReference<UserPrincipal> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            seen.set(UserContext.get());
            assertThat(MDC.get("uid")).isEqualTo("1001");
        });

        assertThat(seen.get().userId()).isEqualTo(1001L);
        assertThat(seen.get().username()).isEqualTo("alice");
        assertThat(seen.get().role()).isEqualTo("USER");
        // finally 清理
        assertThat(UserContext.get()).isNull();
        assertThat(MDC.get("uid")).isNull();
    }

    @Test
    void should_treat_absent_headers_as_anonymous() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/bank/positions");
        AtomicReference<UserPrincipal> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(UserContext.get()));

        assertThat(seen.get()).isNull();
        assertThat(UserContext.get()).isNull();
    }

    @Test
    void should_treat_non_numeric_user_id_as_anonymous() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("X-User-Id", "not-a-number");
        AtomicReference<UserPrincipal> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(UserContext.get()));

        assertThat(seen.get()).isNull();
        assertThat(UserContext.get()).as("非法头也必须保证清理").isNull();
    }

    /** 异常路径：finally 仍必须清理上下文（rev-qual R1：AssertJ 直断异常类型 + MDC 清理）。 */
    @Test
    void should_clear_context_even_when_downstream_throws() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("X-User-Id", "42");

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
                            throw new ServletException("boom");
                        }))
                .as("下游异常必须原样抛出")
                .isInstanceOf(ServletException.class)
                .hasMessage("boom");

        assertThat(UserContext.get()).as("异常路径也必须清理").isNull();
        assertThat(MDC.get("uid")).as("异常路径 MDC uid 也必须清理").isNull();
    }
}
