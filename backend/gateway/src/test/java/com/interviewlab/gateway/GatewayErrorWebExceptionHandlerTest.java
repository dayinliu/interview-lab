package com.interviewlab.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.gateway.web.GatewayErrorWebExceptionHandler;
import com.interviewlab.gateway.web.GatewayJsonResponses;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 网关统一错误处理：404（未匹配路由）/ 503（服务不可用）/ 429（限流）/ 兜底 500
 * 统一封装为 Result JSON envelope；响应绝不返回 200 假成功、不泄露堆栈。
 */
class GatewayErrorWebExceptionHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final GatewayErrorWebExceptionHandler handler =
            new GatewayErrorWebExceptionHandler(new GatewayJsonResponses(new ObjectMapper()));

    private JsonNode handle(MockServerWebExchange exchange, Throwable ex) throws Exception {
        handler.handle(exchange, ex).block(java.time.Duration.ofSeconds(5));
        String body = exchange.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(5));
        return MAPPER.readTree(body == null || body.isEmpty() ? "{}" : body);
    }

    @Test
    void should_wrap_unmatched_route_404_as_g5301_envelope() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/unknown-svc/anything").build());
        JsonNode body = handle(exchange, new ResponseStatusException(HttpStatus.NOT_FOUND, "route not found"));

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(body.get("code").asText()).isEqualTo("G5301");
        assertThat(body.get("traceId").isTextual()).isTrue();
        assertThat(body.get("data").isNull()).isTrue();
    }

    @Test
    void should_wrap_service_unavailable_503_as_g5301_envelope() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/bank/questions").build());
        JsonNode body = handle(exchange,
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to find instance"));

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(body.get("code").asText()).isEqualTo("G5301");
    }

    @Test
    void should_wrap_rate_limited_429_as_g5101_envelope_with_retry_after() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/ai/chat").build());
        JsonNode body = handle(exchange, new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "blocked"));

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(body.get("code").asText()).isEqualTo("G5101");
        assertThat(exchange.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("1");
    }

    @Test
    void should_wrap_unknown_exception_as_g9901_without_stack_leak() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/x").build());
        JsonNode body = handle(exchange, new IllegalStateException("jdbc:mysql://secret-internal"));

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(body.get("code").asText()).isEqualTo("G9901");
        assertThat(body.get("message").asText()).isEqualTo("系统开小差了");
        assertThat(body.toString()).doesNotContain("jdbc");
    }

    @Test
    void should_not_write_when_response_already_committed() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/x").build());
        exchange.getResponse().setComplete().block();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> handler.handle(exchange, new IllegalStateException("late error"))
                                .block(java.time.Duration.ofSeconds(5)))
                .as("已提交的响应直接向上传播错误")
                .isInstanceOf(IllegalStateException.class);
    }
}
