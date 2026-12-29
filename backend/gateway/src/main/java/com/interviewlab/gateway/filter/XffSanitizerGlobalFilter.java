package com.interviewlab.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 入站 X-Forwarded-For 净化（rev-sec R1 F1：XFF 伪造绕限流收口）。
 *
 * <p>SCG 的 XForwardedHeadersFilter 对入站 XFF 采用 <b>append</b> 语义：客户端注入的
 * 伪首跳会被保留在链首，下游若取首跳即取到伪造 IP——限流/审计按伪 IP 记账，可被
 * 每请求换 IP 完全绕过。本过滤器在转发前<b>剥离整个入站 XFF</b>，使
 * XForwardedHeadersFilter 以网关观测到的真实 remoteAddr 作为<b>唯一一跳</b>重写，
 * 下游（svc-user HttpRequests 末跳取值）恒读到可信 IP。</p>
 *
 * <p>拓扑前提（当前成立）：gateway 即互联网边缘（compose 仅发布 8080 业务端口，
 * 客户端直连网关）。若未来接入可信前置代理/LB，需改为按可信代理白名单重写而非
 * 全剥离——登记于评审报告积压节，随生产化部署形态决策。</p>
 */
@Component
public class XffSanitizerGlobalFilter implements GlobalFilter, Ordered {

    public static final String X_FORWARDED_FOR = "X-Forwarded-For";

    /** 早于 JwtAuthGlobalFilter(-200)/TraceIdGlobalFilter(-300) 之前执行，链首净化。 */
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return chain.filter(exchange.mutate()
                .request(r -> r.headers(h -> h.remove(X_FORWARDED_FOR)))
                .build());
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
