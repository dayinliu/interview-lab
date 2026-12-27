package com.interviewlab.common.security;

import com.interviewlab.common.web.TraceIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 用户上下文过滤器（Servlet 条件装配，02 §4）：
 * 从网关透传头 {@code X-User-Id} / {@code X-User-Name} / {@code X-User-Role}
 * 装配 {@link UserContext} 并写 MDC {@code uid}；{@code finally} 必清理。
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class UserContextFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(UserContextFilter.class);

    public static final String HEADER_USER_ID = "X-User-Id";
    public static final String HEADER_USER_NAME = "X-User-Name";
    public static final String HEADER_USER_ROLE = "X-User-Role";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String userId = request.getHeader(HEADER_USER_ID);
            if (userId != null && !userId.isBlank()) {
                try {
                    long uid = Long.parseLong(userId.trim());
                    UserContext.set(new UserPrincipal(
                            uid,
                            request.getHeader(HEADER_USER_NAME),
                            request.getHeader(HEADER_USER_ROLE)));
                    MDC.put(TraceIdFilter.MDC_UID, userId.trim());
                } catch (NumberFormatException e) {
                    log.warn("[UserContext] 非法 X-User-Id 头: {}，按匿名处理", userId);
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            UserContext.clear();
            MDC.remove(TraceIdFilter.MDC_UID);
        }
    }
}
