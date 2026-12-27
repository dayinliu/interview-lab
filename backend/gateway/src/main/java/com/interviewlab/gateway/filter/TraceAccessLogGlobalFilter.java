package com.interviewlab.gateway.filter;

import com.interviewlab.common.web.SwTraceIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 访问日志全局过滤器（M0-2，docs/08-链路追踪设计.md §4，WebFlux 侧日志关联）：
 *
 * <ul>
 *   <li><b>活动入口捕获</b>：在过滤器链最前段（{@link TraceIdGlobalFilter} 之后、JWT 之前）
 *       捕获请求号（exchange attribute，由 TraceIdGlobalFilter 装载）与 swTraceId
 *       （toolkit {@code TraceContext.traceId()}，无 Agent 时规整为 "-"），随
 *       {@code exchange.getAttributes()} 向下游/错误处理传递；</li>
 *   <li><b>结束/异常/取消统一输出</b>：{@code doFinally} 中输出<b>一条</b>脱敏结构化日志——
 *       仅含 操作(方法+路径)/状态/耗时/请求号/swTraceId，<b>绝不记录敏感头/体</b>
 *       （Authorization/Cookie/Token/查询串一律不落日志，路径取 rawPath 不含 query）；</li>
 *   <li><b>绝不残留 MDC</b>：Netty 线程池上不调用 {@code MDC.put}——swTraceId 只进本条
 *       日志消息与 exchange attribute，避免 Reactor 线程切换导致串号/泄漏。</li>
 * </ul>
 *
 * <p>纯观测过滤器：不短路、不改写请求/响应，任何失败不得影响转发链。</p>
 */
@Component
public class TraceAccessLogGlobalFilter implements GlobalFilter, Ordered {

    /** 晚于 TraceIdGlobalFilter(-300) 捕获请求号，早于 JwtAuth(-200) 覆盖全部出口（含拒绝路径）。 */
    public static final int ORDER = -290;

    public static final String ATTR_SW_TRACE_ID = "lab.swTraceId";

    private static final Logger log = LoggerFactory.getLogger(TraceAccessLogGlobalFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        final long startNanos = System.nanoTime();
        final ServerHttpRequest request = exchange.getRequest();
        // 活动入口捕获两种 ID（toolkit no-op 安全：无 Agent → "-"）
        final String requestId = String.valueOf(
                exchange.getAttributes().getOrDefault(TraceIdGlobalFilter.ATTR_TRACE_ID, "-"));
        final String swTraceId = SwTraceIds.current();
        exchange.getAttributes().put(ATTR_SW_TRACE_ID, swTraceId);
        final String operation = request.getMethod().name() + " " + request.getURI().getRawPath();

        return chain.filter(exchange)
                .doFinally(signal -> emit(startNanos, operation, exchange, requestId, swTraceId,
                        signal.name().toLowerCase(java.util.Locale.ROOT)));
    }

    /** 结束/异常/取消各出口的统一脱敏结构化访问日志（单条，仅白名单字段）。 */
    private void emit(long startNanos, String operation, ServerWebExchange exchange,
                      String requestId, String swTraceId, String signal) {
        try {
            long costMs = (System.nanoTime() - startNanos) / 1_000_000;
            HttpStatusCode status = exchange.getResponse().getStatusCode();
            int statusCode = status != null ? status.value() : 0;
            // 结构化 key=value 单行；traceId=X-Request-Id 请求号，swTraceId 与其严格独立
            log.info("op={} status={} costMs={} signal={} traceId={} swTraceId={}",
                    operation, statusCode, costMs, signal, requestId, swTraceId);
        } catch (Exception ignore) {
            // 纯观测路径：任何异常不得影响响应收尾
        }
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
