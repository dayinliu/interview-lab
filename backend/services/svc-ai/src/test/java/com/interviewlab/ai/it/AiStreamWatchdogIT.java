package com.interviewlab.ai.it;

import com.interviewlab.ai.AiServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static com.interviewlab.ai.it.AiITSupport.Resp;
import static com.interviewlab.ai.it.AiITSupport.SseEvent;
import static com.interviewlab.ai.it.AiITSupport.buildClient;
import static com.interviewlab.ai.it.AiITSupport.get;
import static com.interviewlab.ai.it.AiITSupport.postSse;
import static com.interviewlab.ai.it.AiITSupport.resetAiRedisKeys;
import static com.interviewlab.ai.it.AiITSupport.send;
import static com.interviewlab.ai.it.AiITSupport.user;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * rev-arch F4 / rev-sec S2 读停滞看门狗回归（真实 HTTP 栈，stream-timeout=2s）：
 * 上游发完响应头 + 1 个 delta 后<b>静默断流</b>（不发数据也不关连接）——
 * {@code readLine} 阻塞期间请求超时（仅覆盖到响应头）与行级 deadline 均不可达；
 * watchdog 到期关流释放线程 → SSE error(A5201)/同步 envelope + <b>chat 配额退还</b>
 * （/quota used 回 0）。流式与同步两条路径均覆盖。
 */
@SpringBootTest(classes = AiServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-ai-tables.sql")
class AiStreamWatchdogIT extends AiITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    private RestTemplate rest;

    @MockBean
    private com.interviewlab.api.contract.client.BankInternalClient bankClient;
    @MockBean
    private com.interviewlab.api.contract.client.LearningInternalClient learningClient;
    @MockBean
    private com.interviewlab.api.contract.client.OpsAuditInternalClient auditClient;

    static final StubUpstreamServer STUB = new StubUpstreamServer();

    @DynamicPropertySource
    static void stubProps(DynamicPropertyRegistry registry) throws IOException {
        int stubPort = STUB.start();
        registry.add("v2.ai.upstream.api-key", () -> "it-stub-key");
        registry.add("v2.ai.upstream.base-url", () -> "http://127.0.0.1:" + stubPort);
        registry.add("v2.ai.upstream.sentinel-resource", () -> "it-upstream-watchdog");
        registry.add("v2.ai.upstream.breaker-min-request-amount", () -> "1000");
        registry.add("v2.ai.upstream.rate-limit-per-min", () -> "10000");
        // 2s 整体超时：watchdog 到期关流（测试用短窗，生产默认 60s）
        registry.add("v2.ai.upstream.stream-timeout-seconds", () -> "2");
    }

    @BeforeEach
    void setUp() {
        rest = buildClient();
        resetAiRedisKeys(redis);
        STUB.mode = StubUpstreamServer.Mode.STALL;
    }

    @Test
    void stalled_stream_should_be_released_by_watchdog_with_error_event_and_quota_refund()
            throws Exception {
        long startAt = System.currentTimeMillis();
        List<SseEvent> events = postSse(port, "/chat/stream", user(1),
                Map.of("content", "你会停在哪？"));

        // delta(首 token 正常) → error(A5201)：watchdog 释放阻塞读后归一上游失败
        assertThat(events).hasSize(2);
        assertThat(events.get(0).event()).isEqualTo("delta");
        assertThat(events.get(1).event()).isEqualTo("error");
        assertThat(events.get(1).firstData()).contains("A5201");
        // 停滞释放时序：整体超时（2s）+ 关流/回传余量内结束，而非永久挂起
        assertThat(System.currentTimeMillis() - startAt)
                .as("停滞流须在超时窗内释放").isLessThan(15_000L);

        // 配额退款（rev-qual F8 补偿口径）：消耗 1 → 上游失败退还 → used 0
        Resp quota = get(rest, port, "/quota", user(1));
        assertThat(quota.data().get("chat").get("used").asLong()).isZero();
    }

    @Test
    void stalled_sync_should_return_a5201_envelope_with_quota_refund() {
        Resp resp = send(rest, port, "POST", "/chat", user(1),
                Map.of("content", "同步也停滞"));
        assertThat(resp.status()).isEqualTo(502);
        assertThat(resp.codeText()).isEqualTo("A5201");

        Resp quota = get(rest, port, "/quota", user(1));
        assertThat(quota.data().get("chat").get("used").asLong())
                .as("同步路径上游失败同样退还当次配额").isZero();
    }
}
