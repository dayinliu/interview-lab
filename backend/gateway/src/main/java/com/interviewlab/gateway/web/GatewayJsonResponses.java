package com.interviewlab.gateway.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.gateway.filter.TraceIdGlobalFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;

/**
 * 网关统一 envelope 输出（03 §3.1）：失败码 + 语义化 HTTP 状态 + traceId + ISO-8601 时间戳。
 * 供 JwtAuth/RoleCheck/Sentinel/错误处理器共用；绝不返回 200 假成功、绝不泄露堆栈。
 */
@Component
public class GatewayJsonResponses {

    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private final ObjectMapper objectMapper;

    public GatewayJsonResponses(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Mono<Void> write(ServerWebExchange exchange, HttpStatus status, ErrorCode errorCode) {
        return write(exchange, status, errorCode, errorCode.getDefaultMessage(), null);
    }

    public Mono<Void> write(ServerWebExchange exchange, HttpStatus status, ErrorCode errorCode, String message) {
        return write(exchange, status, errorCode, message, null);
    }

    /**
     * 解析当前交换的 traceId（rev-qual R1 Major）：缺失时生成并<b>写回 exchange attributes</b>，
     * 保证同一交换内响应头 {@code X-Request-Id} 与响应体 {@code traceId} 100% 一致
     * （含未经过滤器直接进入错误处理/Sentinel 拦截的路径）。幂等：已存在则原样返回。
     */
    public String resolveTraceId(ServerWebExchange exchange) {
        Object attr = exchange.getAttributes().get(TraceIdGlobalFilter.ATTR_TRACE_ID);
        if (attr != null) {
            return attr.toString();
        }
        String traceId = TraceIdGlobalFilter.newTraceId();
        exchange.getAttributes().put(TraceIdGlobalFilter.ATTR_TRACE_ID, traceId);
        return traceId;
    }

    /** envelope 字节生成（03 §3.1 结构）：供 write() 与 Sentinel BlockRequestHandler 共用。 */
    public byte[] envelopeBytes(ServerWebExchange exchange, HttpStatus status, ErrorCode errorCode, String message) {
        String traceId = resolveTraceId(exchange);
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("code", errorCode.getCode());
        body.put("message", message);
        body.put("data", null);
        body.put("traceId", traceId);
        body.put("timestamp", OffsetDateTime.now(ZoneOffset.ofHours(8)).format(TIMESTAMP_FORMAT));
        try {
            return objectMapper.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("网关 envelope 序列化失败", e);
        }
    }

    /** retryAfterSeconds 非 null 时追加 Retry-After 响应头（429 限流语义，03 §3.3）。 */
    public Mono<Void> write(ServerWebExchange exchange, HttpStatus status, ErrorCode errorCode,
                            String message, String retryAfterSeconds) {
        ServerHttpResponse response = exchange.getResponse();
        if (retryAfterSeconds != null) {
            response.getHeaders().set(HttpHeaders.RETRY_AFTER, retryAfterSeconds);
        }
        response.setStatusCode(status);
        response.getHeaders().setContentType(new MediaType(
                MediaType.APPLICATION_JSON.getType(), MediaType.APPLICATION_JSON.getSubtype(), StandardCharsets.UTF_8));
        // 错误响应也必带 X-Request-Id（与 envelope body 的 traceId 同源：resolveTraceId 幂等回填）
        response.getHeaders().set(TraceIdGlobalFilter.HEADER, resolveTraceId(exchange));
        byte[] bytes = envelopeBytes(exchange, status, errorCode, message);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}
