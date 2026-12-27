package com.interviewlab.gateway;

import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.GatewayCallbackManager;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.gateway.config.SentinelGatewayConfig;
import com.interviewlab.gateway.web.GatewayJsonResponses;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sentinel 网关流控（02 §7）：默认规则随启动加载（bank 100 / exam 30 / ai 10 QPS）；
 * 命中流控统一 429 G5101 + Retry-After。
 */
class SentinelGatewayConfigTest {

    @Test
    void should_load_frozen_default_rules_at_startup() {
        SentinelGatewayConfig config = new SentinelGatewayConfig(
                new GatewayJsonResponses(new ObjectMapper()));
        config.initRulesAndHandler();

        Collection<GatewayFlowRule> rules = GatewayRuleManager.getRules();
        Map<String, Double> qpsByResource = rules.stream()
                .collect(Collectors.toMap(GatewayFlowRule::getResource, GatewayFlowRule::getCount));

        assertThat(qpsByResource).containsEntry("svc-bank", 100.0);
        assertThat(qpsByResource).containsEntry("svc-exam", 30.0);
        assertThat(qpsByResource).containsEntry("svc-ai", 10.0);
        // admin 子路由同阈值
        assertThat(qpsByResource).containsEntry("svc-bank-admin", 100.0);
        assertThat(qpsByResource).containsEntry("svc-exam-admin", 30.0);
        assertThat(qpsByResource).containsEntry("svc-ai-admin", 10.0);
    }

    @Test
    void blocked_requests_should_get_429_g5101_with_retry_after_and_request_id() throws Exception {
        GatewayJsonResponses responses = new GatewayJsonResponses(new ObjectMapper());
        SentinelGatewayConfig config = new SentinelGatewayConfig(responses);
        config.initRulesAndHandler();

        BlockRequestHandler blockHandler = GatewayCallbackManager.getBlockHandler();
        assertThat(blockHandler).isNotNull();

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/ai/chat/stream").build());
        org.springframework.web.reactive.function.server.ServerResponse response =
                blockHandler.handleRequest(exchange, new FlowException("flow blocked"))
                        .block(java.time.Duration.ofSeconds(5));

        // rev-qual R1：真实状态码 + Retry-After + X-Request-Id 响应头
        assertThat(response).isNotNull();
        assertThat(response.statusCode().value()).isEqualTo(429);
        assertThat(response.headers().getFirst("Retry-After")).isEqualTo("1");
        String requestId = response.headers().getFirst("X-Request-Id");
        assertThat(requestId).as("限流响应必须携带 32 位 hex X-Request-Id").matches("[0-9a-f]{32}");

        // envelope body：code=G5101 且 traceId 与响应头 X-Request-Id 完全一致
        byte[] entity = ((org.springframework.web.reactive.function.server.EntityResponse<byte[]>) response)
                .entity();
        Map<?, ?> json = new ObjectMapper().readValue(entity, Map.class);
        assertThat(json.get("code")).isEqualTo("G5101");
        assertThat(json.get("traceId"))
                .as("响应头 X-Request-Id 与 body traceId 必须 100% 相同")
                .isEqualTo(requestId);
    }
}
