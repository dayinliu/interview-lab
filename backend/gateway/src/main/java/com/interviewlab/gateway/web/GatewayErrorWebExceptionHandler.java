package com.interviewlab.gateway.web;

import com.interviewlab.common.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 网关统一错误处理（03 §3，禁止 200 假成功、禁止泄露堆栈）：
 * 未匹配路由（404）、服务不可用/降级（503 G5301）、限流（429 G5101）等统一封装 Result JSON。
 *
 * <p>404 未匹配路由复用 G5301 作为信封码（网关「资源/服务不可达」兜底语义，任务书 404 G5301 约定；
 * 03 §3.4 暂无网关 404 专属注册码，如需独立码走活页登记 G5302，见交接说明）。</p>
 */
@Component
@Order(-2)
public class GatewayErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);

    private final GatewayJsonResponses responses;

    public GatewayErrorWebExceptionHandler(GatewayJsonResponses responses) {
        this.responses = responses;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.error(ex);
        }
        int status = ex instanceof ResponseStatusException rse
                ? rse.getStatusCode().value()
                : HttpStatus.INTERNAL_SERVER_ERROR.value();
        String path = exchange.getRequest().getPath().value();

        switch (status) {
            case 404:
                // 未匹配路由（含 /internal 无路由兜底）：404 + G5301 信封
                log.warn("[Gateway] 404 未匹配路由: {}", path);
                return responses.write(exchange, HttpStatus.NOT_FOUND, ErrorCode.G5301);
            case 429:
                log.warn("[Gateway] 429 限流: {}", path);
                return responses.write(exchange, HttpStatus.TOO_MANY_REQUESTS, ErrorCode.G5101,
                        ErrorCode.G5101.getDefaultMessage(), "1");
            case 502:
                log.warn("[Gateway] 502 上游依赖失败: {}", path);
                return responses.write(exchange, HttpStatus.BAD_GATEWAY, ErrorCode.G5301);
            case 503:
                log.warn("[Gateway] 503 服务不可用/降级: {}", path);
                return responses.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.G5301);
            case 401:
                return responses.write(exchange, HttpStatus.UNAUTHORIZED, ErrorCode.G0201);
            case 403:
                return responses.write(exchange, HttpStatus.FORBIDDEN, ErrorCode.O2101);
            default:
                // 系统内部错误：ERROR 带 traceId 落日志，响应不泄露堆栈（03 §5）
                log.error("[Gateway] 未处理异常 status={}, uri={}, type={}",
                        status, path, ex.getClass().getName(), ex);
                return responses.write(exchange, HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.G9901);
        }
    }
}
