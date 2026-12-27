package com.interviewlab.exam.tracelab;

import com.interviewlab.common.web.TraceIdFilter;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.slf4j.MDC;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.regex.Pattern;

/**
 * trace-lab 探针专用请求号拦截器（M0-2，docs/08 §3）：
 * <b>仅</b>向 Feign 模板透传合法 32 位 hex 的 {@code X-Request-Id}；
 * <b>绝不</b>复制 Authorization / Cookie / Forwarded / X-Forwarded-* 等任何其他头
 * （Feign 模板默认无入站头继承，本拦截器是唯一显式加头点，天然无其他来源）。
 *
 * <p>请求号来源优先级：当前 Servlet 请求头 → MDC（跨线程场景由异步包装显式携带）。
 * 同步/异步两条路径均经此处统一收口。</p>
 */
public class ProbeRequestIdInterceptor implements RequestInterceptor {

    private static final Pattern VALID_TRACE_ID = Pattern.compile("[0-9a-fA-F]{32}");

    @Override
    public void apply(RequestTemplate template) {
        String requestId = currentRequestId();
        if (requestId != null) {
            template.header(TraceIdFilter.HEADER, requestId);
        }
    }

    /** 合法请求号（Servlet 头优先，MDC 兜底）；非法/缺失返回 null（不加头）。 */
    private static String currentRequestId() {
        String fromHeader = null;
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet) {
            fromHeader = servlet.getRequest().getHeader(TraceIdFilter.HEADER);
        }
        if (isValid(fromHeader)) {
            return fromHeader;
        }
        String fromMdc = MDC.get(TraceIdFilter.MDC_TRACE_ID);
        return isValid(fromMdc) ? fromMdc : null;
    }

    private static boolean isValid(String value) {
        return value != null && VALID_TRACE_ID.matcher(value).matches();
    }
}
