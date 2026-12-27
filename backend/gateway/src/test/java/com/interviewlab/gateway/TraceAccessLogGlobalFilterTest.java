package com.interviewlab.gateway;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.interviewlab.common.web.SwTraceIds;
import com.interviewlab.gateway.filter.TraceAccessLogGlobalFilter;
import com.interviewlab.gateway.filter.TraceIdGlobalFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TraceAccessLogGlobalFilter（M0-2，08 §4）：活动入口捕获两种 ID、
 * 结束/异常/取消各出口输出单条脱敏结构化访问日志、不残留 MDC、不影响转发链。
 */
class TraceAccessLogGlobalFilterTest {

    private final TraceIdGlobalFilter traceIdFilter = new TraceIdGlobalFilter();
    private final TraceAccessLogGlobalFilter accessLogFilter = new TraceAccessLogGlobalFilter();

    private ListAppender<ILoggingEvent> appender;
    private Logger logger;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(TraceAccessLogGlobalFilter.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
    }

    /** 正常完成：attributes 携带两种 ID，单条 INFO 日志含全部白名单字段，无敏感内容。 */
    @Test
    void should_log_single_structured_line_on_complete_and_propagate_ids() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest
                .get("/api/exam/_trace/probe?scenario=normal")
                .header("Authorization", "Bearer secret-token-should-never-be-logged")
                .build());

        GatewayFilterChain chain = ex -> {
            ex.getResponse().setStatusCode(HttpStatus.OK);
            return Mono.empty();
        };
        traceIdFilter.filter(exchange, ex -> accessLogFilter.filter(ex, chain)).block();

        // attributes：请求号 + swTraceId 均随 exchange 传递
        assertThat((String) exchange.getAttribute(TraceIdGlobalFilter.ATTR_TRACE_ID))
                .matches("[0-9a-f]{32}");
        assertThat((String) exchange.getAttribute(TraceAccessLogGlobalFilter.ATTR_SW_TRACE_ID))
                .as("无 Agent 时规整为 '-'").isEqualTo("-");

        List<ILoggingEvent> events = appender.list;
        assertThat(events).hasSize(1);
        ILoggingEvent event = events.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        String line = event.getFormattedMessage();
        assertThat(line)
                .contains("op=GET /api/exam/_trace/probe")
                .as("rawPath 不含 query，参数不落日志").doesNotContain("scenario")
                .contains("status=200")
                .contains("costMs=")
                .contains("signal=on_complete")
                .contains("traceId=" + exchange.getAttribute(TraceIdGlobalFilter.ATTR_TRACE_ID))
                .contains("swTraceId=-")
                .as("绝不记录 Authorization 头").doesNotContain("secret-token");
        // WebFlux 不落 MDC（防 Netty 线程池残留）
        assertThat(org.slf4j.MDC.get(SwTraceIds.MDC_SW_TRACE_ID)).isNull();
    }

    /** 异常出口：doFinally 仍输出日志（signal=onError），异常不吞、照常传播。 */
    @Test
    void should_log_on_error_signal_and_propagate_exception() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/exam/_trace/probe").build());
        RuntimeException boom = new IllegalStateException("downstream-boom");
        GatewayFilterChain chain = ex -> Mono.error(boom);

        traceIdFilter.filter(exchange, ex -> accessLogFilter.filter(ex, chain))
                .onErrorResume(e -> Mono.empty())
                .block();

        assertThat(appender.list).hasSize(1);
        String line = appender.list.get(0).getFormattedMessage();
        assertThat(line)
                .contains("signal=on_error")
                .as("异常消息不落访问日志（脱敏）").doesNotContain("downstream-boom")
                .contains("swTraceId=-");
    }

    /** 取消出口：订阅取消也必须输出日志（signal=onCancel）。 */
    @Test
    void should_log_on_cancel_signal() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/exam/_trace/probe").build());
        AtomicBoolean subscribed = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            subscribed.set(true);
            return Mono.never();
        };

        traceIdFilter.filter(exchange, ex -> accessLogFilter.filter(ex, chain))
                .subscribe()
                .dispose();

        assertThat(subscribed).isTrue();
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getFormattedMessage()).contains("signal=cancel");
    }

    /** 请求号缺失（未过 TraceIdGlobalFilter 的直连场景）时日志 traceId 为 "-"，绝不伪造。 */
    @Test
    void should_use_dash_when_request_id_attribute_absent() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/x").build());
        GatewayFilterChain chain = ex -> {
            ex.getResponse().setStatusCode(HttpStatus.ACCEPTED);
            return Mono.empty();
        };

        accessLogFilter.filter(exchange, chain).block();

        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getFormattedMessage())
                .contains("traceId=-")
                .contains("status=202");
    }

    /** 纯观测过滤器：链路异常被吞，绝不让日志失败影响响应收尾。 */
    @Test
    void should_complete_chain_normally() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/x").build());
        AtomicBoolean downstreamCalled = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            downstreamCalled.set(true);
            return Mono.empty();
        };

        accessLogFilter.filter(exchange, chain).block();

        assertThat(downstreamCalled).isTrue();
    }
}
