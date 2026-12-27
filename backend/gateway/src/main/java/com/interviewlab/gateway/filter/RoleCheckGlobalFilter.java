package com.interviewlab.gateway.filter;

import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.gateway.web.GatewayJsonResponses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.regex.Pattern;

/**
 * 角色校验全局过滤器（backstop，02 §3.2）：凡命中 {@code /api/admin/**} 或
 * {@code /api/{svc}/admin/**} 强制 {@code role == ADMIN}，否则 403 O2101。
 * 与路由级 {@link RoleCheckGatewayFilterFactory} 双保险。
 */
@Component
public class RoleCheckGlobalFilter implements GlobalFilter, Ordered {

    public static final int ORDER = -100;

    /** /api/admin/** 与 /api/{svc}/admin/**。 */
    public static final Pattern ADMIN_PATH = Pattern.compile("^/api/(admin|[^/]+/admin)(/.*)?$");

    /** 健康检查与 OpenAPI 聚合文档只读探针放行（兼容 StripPrefix 前后路径，与 JwtAuthGlobalFilter 白名单一致）。 */
    private static final Pattern PUBLIC_PROBE_PATH = Pattern.compile("^(?:/api/[^/]+)?/(actuator/health|v3/api-docs)$");

    private static final Logger log = LoggerFactory.getLogger(RoleCheckGlobalFilter.class);

    private final GatewayJsonResponses responses;

    public RoleCheckGlobalFilter(GatewayJsonResponses responses) {
        this.responses = responses;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (!ADMIN_PATH.matcher(path).matches()) {
            return chain.filter(exchange);
        }
        return enforce(exchange, chain, responses);
    }

    /**
     * 共享校验逻辑（全局过滤器与路由级工厂共用）：
     * 1) backstop 原始路径护栏（与 JwtAuth 同规则，双保险防规范化绕过）；
     * 2) 只有 JwtAuth 写入的 ADMIN 身份放行，其余（匿名/USER）一律 403 O2101。
     */
    public static Mono<Void> enforce(ServerWebExchange exchange,
                                     GatewayFilterChain chain,
                                     GatewayJsonResponses responses) {
        String path = exchange.getRequest().getPath().value();
        // backstop：凡命中管理路径的请求，原始路径必须已通过护栏校验（rev-sec R1）
        if (RequestPathGuard.isMalformed(exchange.getRequest().getURI().getRawPath())) {
            log.warn("[RoleCheck] 拒绝含危险序列的管理路径请求: {}", exchange.getRequest().getURI().getRawPath());
            return responses.write(exchange, HttpStatus.BAD_REQUEST, ErrorCode.G0101);
        }
        if (HttpMethod.GET.equals(exchange.getRequest().getMethod())
                && PUBLIC_PROBE_PATH.matcher(path).matches()) {
            return chain.filter(exchange);
        }
        Object attr = exchange.getAttributes().get(JwtAuthGlobalFilter.ATTR_PRINCIPAL);
        if (attr instanceof UserPrincipal principal && principal.isAdmin()) {
            return chain.filter(exchange);
        }
        log.warn("[RoleCheck] 拒绝非 ADMIN 访问管理路径: {}", path);
        return responses.write(exchange, HttpStatus.FORBIDDEN, ErrorCode.O2101);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
