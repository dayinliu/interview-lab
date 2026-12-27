package com.interviewlab.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * traceId 过滤器（Servlet 专属，经 SERVLET 条件装配，03 §5 / 02 §12）：
 * 读取 {@code X-Request-Id} 请求头（无则生成 32 位 hex），写入 MDC（键 {@code traceId}）
 * 并回写响应头；{@code finally} 中必须清理 MDC，防止线程池复用泄漏。
 *
 * <p>M0-2（docs/08 §4）新增：独立 MDC 键 {@code swTraceId}——在活动 span 内经
 * toolkit {@code TraceContext.traceId()} 读取，未挂 Agent/无上下文时规整为 {@code "-"}；
 * <b>绝不</b>用请求号冒充。两个键均在 {@code finally} 清理，语义互不影响。</p>
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_UID = "uid";

    private static final Pattern VALID_TRACE_ID = Pattern.compile("[0-9a-fA-F]{32}");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String traceId = isValid(incoming) ? incoming : newTraceId();
        try {
            MDC.put(MDC_TRACE_ID, traceId);
            // swTraceId 与请求号严格独立：无 Agent/无活动 span → "-"（08 §4，禁止冒充）
            MDC.put(SwTraceIds.MDC_SW_TRACE_ID, SwTraceIds.current());
            response.setHeader(HEADER, traceId);
            filterChain.doFilter(request, response);
        } finally {
            // 线程池复用泄漏防线：异常路径也必须清理（两个观测键都要清）
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(SwTraceIds.MDC_SW_TRACE_ID);
        }
    }

    private static boolean isValid(String traceId) {
        return traceId != null && VALID_TRACE_ID.matcher(traceId).matches();
    }

    /** 32 位小写 hex traceId。 */
    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
