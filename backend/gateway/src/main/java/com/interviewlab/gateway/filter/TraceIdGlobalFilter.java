package com.interviewlab.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * traceId 全局过滤器（最高优先级，02 §12）：
 * 透传/生成 32 位 hex {@code X-Request-Id}——非法/缺失即重新生成，
 * 写入下游请求头、响应头与 exchange attribute（供错误 envelope 携带）。
 */
@Component
public class TraceIdGlobalFilter implements GlobalFilter, Ordered {

    public static final int ORDER = -300;
    public static final String HEADER = "X-Request-Id";
    public static final String ATTR_TRACE_ID = "lab.traceId";

    private static final Pattern VALID_TRACE_ID = Pattern.compile("[0-9a-fA-F]{32}");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(HEADER);
        String traceId = isValid(incoming) ? incoming : newTraceId();
        exchange.getAttributes().put(ATTR_TRACE_ID, traceId);
        exchange.getResponse().getHeaders().set(HEADER, traceId);
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER, traceId);
            return Mono.empty();
        });
        ServerWebExchange mutated = exchange.mutate()
                .request(r -> r.headers(h -> {
                    h.remove(HEADER);
                    h.set(HEADER, traceId);
                }))
                .build();
        return chain.filter(mutated);
    }

    private static boolean isValid(String traceId) {
        return traceId != null && VALID_TRACE_ID.matcher(traceId).matches();
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
