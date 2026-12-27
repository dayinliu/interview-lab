package com.interviewlab.gateway.config;

import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.GatewayCallbackManager;
import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.gateway.web.GatewayJsonResponses;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Sentinel 网关流控（02 §7，冻结）：
 * route /api/bank/** 100 QPS、/api/exam/** 30 QPS、/api/ai/** 10 QPS；
 * 超限统一 429 G5101（带 Retry-After）。规则随启动常驻加载（jar 内默认，保证离线可用），
 * dashboard/Nacos 推送可覆盖（dev 后续阶段接入）。
 *
 * <p>说明：admin 子路由（svc-*-admin）与主路由共用同一阈值；热点参数(uid) 20 次/分钟与
 * A5102 响应码随 svc-ai 热点规则接入（M5），见交接说明。</p>
 */
@Configuration
public class SentinelGatewayConfig {

    public static final int BANK_QPS = 100;
    public static final int EXAM_QPS = 30;
    public static final int AI_QPS = 10;

    private static final Logger log = LoggerFactory.getLogger(SentinelGatewayConfig.class);

    private final GatewayJsonResponses responses;

    public SentinelGatewayConfig(GatewayJsonResponses responses) {
        this.responses = responses;
    }

    @PostConstruct
    public void initRulesAndHandler() {
        GatewayRuleManager.loadRules(defaultRules());
        GatewayCallbackManager.setBlockHandler(this::onBlocked);
        log.info("[Sentinel] 网关流控默认规则已加载: bank={} QPS, exam={} QPS, ai={} QPS",
                BANK_QPS, EXAM_QPS, AI_QPS);
    }

    /** 默认网关流控规则（含 admin 子路由同阈值）。 */
    public static java.util.Set<GatewayFlowRule> defaultRules() {
        java.util.Set<GatewayFlowRule> rules = new java.util.LinkedHashSet<>();
        rules.add(routeRule("svc-bank", BANK_QPS));
        rules.add(routeRule("svc-bank-admin", BANK_QPS));
        rules.add(routeRule("svc-exam", EXAM_QPS));
        rules.add(routeRule("svc-exam-admin", EXAM_QPS));
        rules.add(routeRule("svc-ai", AI_QPS));
        rules.add(routeRule("svc-ai-admin", AI_QPS));
        return java.util.Collections.unmodifiableSet(rules);
    }

    private static GatewayFlowRule routeRule(String resource, int qps) {
        GatewayFlowRule rule = new GatewayFlowRule(resource);
        rule.setGrade(RuleConstant.FLOW_GRADE_QPS);
        rule.setCount(qps);
        rule.setIntervalSec(1);
        return rule;
    }

    /**
     * 429 G5101 + Retry-After + X-Request-Id（03 §3.3 x51x 语义；rev-qual R1 补齐响应头，
     * 保证限流响应头 traceId 与 envelope body traceId 同源）；Sentinel 1.8.6 SCG 适配器契约：Mono&lt;ServerResponse&gt;。
     */
    private Mono<ServerResponse> onBlocked(ServerWebExchange exchange, Throwable t) {
        String traceId = responses.resolveTraceId(exchange);
        byte[] body = responses.envelopeBytes(exchange, HttpStatus.TOO_MANY_REQUESTS,
                ErrorCode.G5101, ErrorCode.G5101.getDefaultMessage());
        return ServerResponse.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .header(com.interviewlab.gateway.filter.TraceIdGlobalFilter.HEADER, traceId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body);
    }
}
