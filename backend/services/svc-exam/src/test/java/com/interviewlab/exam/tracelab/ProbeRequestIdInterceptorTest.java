package com.interviewlab.exam.tracelab;

import feign.RequestTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ProbeRequestIdInterceptor（docs/08 §3）：Feign 模板<b>仅</b>透传合法 32 位 hex
 * {@code X-Request-Id}，绝不复制 Authorization/Cookie/Forwarded/X-Forwarded-*。
 */
class ProbeRequestIdInterceptorTest {

    private static final String VALID_ID = "0123456789abcdef0123456789abcdef";

    private final ProbeRequestIdInterceptor interceptor = new ProbeRequestIdInterceptor();

    @BeforeEach
    @AfterEach
    void cleanupContext() {
        RequestContextHolder.resetRequestAttributes();
        MDC.clear();
    }

    private static void bindRequest(MockHttpServletRequest request) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /** 合法请求号透传；携带的敏感头绝不进入模板（模板仅一个头）。 */
    @Test
    void passes_only_valid_request_id_and_never_sensitive_headers() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", VALID_ID);
        // 浏览器/网关来源的敏感与转发特征头——拦截器唯一红线：绝不复制
        request.addHeader("Authorization", "Bearer secret-token");
        request.addHeader("Cookie", "SESSIONID=xyz");
        request.addHeader("X-Forwarded-For", "10.1.2.3");
        request.addHeader("Forwarded", "for=10.1.2.3");
        bindRequest(request);

        RequestTemplate template = new RequestTemplate();
        interceptor.apply(template);

        assertThat(template.headers().keySet()).as("模板唯一头 = X-Request-Id").containsExactly("X-Request-Id");
        assertThat(template.headers().get("X-Request-Id")).containsExactly(VALID_ID);
    }

    /** 请求头非法时回退 MDC（异步场景跨线程由包装显式携带）。 */
    @Test
    void falls_back_to_mdc_when_header_invalid() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "not-hex");
        bindRequest(request);
        MDC.put("traceId", VALID_ID);

        RequestTemplate template = new RequestTemplate();
        interceptor.apply(template);

        assertThat(template.headers().get("X-Request-Id")).containsExactly(VALID_ID);
    }

    /** 无任何合法来源：不加头（bank 侧 TraceIdFilter 自行生成，绝不伪造）。 */
    @Test
    void adds_no_header_when_no_valid_source() {
        RequestTemplate template = new RequestTemplate();
        interceptor.apply(template);
        assertThat(template.headers().keySet()).isEmpty();
    }

    /** MDC 请求号非法（非 32 hex）也不得透传。 */
    @Test
    void rejects_illegal_mdc_request_id() {
        MDC.put("traceId", "zzz");
        RequestTemplate template = new RequestTemplate();
        interceptor.apply(template);
        assertThat(template.headers().keySet()).isEmpty();
    }
}
