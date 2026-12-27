package com.interviewlab.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.gateway.filter.JwtAuthGlobalFilter;
import com.interviewlab.gateway.filter.RoleCheckGatewayFilterFactory;
import com.interviewlab.gateway.web.GatewayJsonResponses;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** 路由级 RoleCheck 过滤器工厂：强制 role == ADMIN（与全局 backstop 同源逻辑）。 */
class RoleCheckGatewayFilterFactoryTest {

    private final GatewayJsonResponses responses = new GatewayJsonResponses(new ObjectMapper());
    private final GatewayFilter filter = new RoleCheckGatewayFilterFactory(responses).apply(new RoleCheckGatewayFilterFactory.Config());

    private static final GatewayFilterChain PASS_THROUGH = exchange -> Mono.empty();

    @Test
    void should_pass_admin_through() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/bank/admin/questions").build());
        exchange.getAttributes().put(JwtAuthGlobalFilter.ATTR_PRINCIPAL,
                new UserPrincipal(1L, "root", "ADMIN"));
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.filter(exchange, ex -> {
            chained.set(true);
            return Mono.empty();
        }).block();

        assertThat(chained.get()).isTrue();
    }

    @Test
    void should_reject_user_with_403_o2101() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/bank/admin/questions").build());
        exchange.getAttributes().put(JwtAuthGlobalFilter.ATTR_PRINCIPAL,
                new UserPrincipal(1001L, "alice", "USER"));
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.filter(exchange, ex -> {
            chained.set(true);
            return Mono.empty();
        }).block();

        assertThat(chained.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(5))).contains("O2101");
    }

    @Test
    void should_reject_anonymous_with_403_o2101() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/admin/overview").build());
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.filter(exchange, ex -> {
            chained.set(true);
            return Mono.empty();
        }).block();

        assertThat(chained.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
