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
import java.util.Map;

import static com.interviewlab.ai.it.AiITSupport.StubUpstreamServer.Mode;
import static com.interviewlab.ai.it.AiITSupport.get;
import static com.interviewlab.ai.it.AiITSupport.resetAiRedisKeys;
import static com.interviewlab.ai.it.AiITSupport.send;
import static com.interviewlab.ai.it.AiITSupport.user;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-AI5 上游熔断与超时演练（06 M5 门禁「熔断演练记录」的自动化形态；
 * 02 §7 冻结：svc-ai→DeepSeek 异常比例 50%、半开探测）。
 * 单方法全序推进，杜绝熔断全局状态在用例间互扰：
 * 超时失败 → 上游 500 失败 → 比例超阈 OPEN（请求不再到达上游）→
 * 恢复窗口后 STREAM 半开探测成功 → CLOSED。
 */
@SpringBootTest(classes = AiServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-ai-tables.sql")
class AiUpstreamBreakerIT extends AiITSupport {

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
        registry.add("v2.ai.upstream.sentinel-resource", () -> "it-upstream-breaker");
        // 演练参数收紧：最小 2 次 / 窗口 2s / 比例 0.5（02 §7）/ 恢复 1s / 超时 2s
        registry.add("v2.ai.upstream.breaker-min-request-amount", () -> "2");
        registry.add("v2.ai.upstream.breaker-stat-interval-ms", () -> "2000");
        registry.add("v2.ai.upstream.breaker-recover-seconds", () -> "1");
        registry.add("v2.ai.upstream.stream-timeout-seconds", () -> "2");
        registry.add("v2.ai.upstream.rate-limit-per-min", () -> "10000");
    }

    @BeforeEach
    void setUp() {
        rest = buildClient();
        resetAiRedisKeys(redis);
    }

    @Test
    void breaker_drill_timeout_then_500_should_open_and_half_open_recover() throws Exception {
        // ① 超时失败（HANG 3s > 超时 2s → HttpTimeoutException）：真实超时链路
        STUB.mode = Mode.HANG;
        long startNanos = System.nanoTime();
        Resp timeoutResp = send(rest, port, "POST", "/chat", user(1), Map.of("content", "慢上游"));
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        assertThat(timeoutResp.status()).isEqualTo(502);
        assertThat(timeoutResp.codeText()).isEqualTo("A5201");
        assertThat(elapsedMs).as("超时应在 ~2s 触发而非等满 HANG 3s").isLessThan(2900);

        // ② 上游 500 失败：窗口 2 次全失败（比例 1.0 > 0.5）→ OPEN
        STUB.mode = Mode.FAIL_500;
        Resp fail = send(rest, port, "POST", "/chat", user(1), Map.of("content", "压力"));
        assertThat(fail.codeText()).isEqualTo("A5201");

        // ③ OPEN 生效：后续请求快速失败，上游请求数不再增长
        Thread.sleep(100);
        int upstreamCalls = STUB.requestCount();
        long blockStart = System.nanoTime();
        Resp blocked = send(rest, port, "POST", "/chat", user(1), Map.of("content", "被熔断"));
        long blockMs = (System.nanoTime() - blockStart) / 1_000_000;
        assertThat(blocked.status()).isEqualTo(502);
        assertThat(blocked.codeText()).isEqualTo("A5201");
        assertThat(STUB.requestCount()).as("OPEN 后不再有新上游请求").isEqualTo(upstreamCalls);
        assertThat(blockMs).as("熔断快速失败（无上游等待）").isLessThan(1000);

        // ④ 恢复窗口 1s 后：HALF_OPEN 单探测；STUB 复位 STREAM → 探测成功 → CLOSED
        STUB.mode = Mode.STREAM;
        Thread.sleep(1200);
        Resp recovered = send(rest, port, "POST", "/chat", user(1), Map.of("content", "恢复探测"));
        assertThat(recovered.status()).as("半开探测成功应恢复: %s", recovered.body()).isEqualTo(200);
        assertThat(recovered.data().get("content").asText()).isEqualTo("同步回答内容");

        // ⑤ CLOSED 后稳定放行
        Resp again = send(rest, port, "POST", "/chat", user(1), Map.of("content", "再次正常"));
        assertThat(again.status()).isEqualTo(200);
        // 配额读数（rev-qual F8 退款口径）：5 次请求各消耗 1 次，其中 3 次
        // （超时/500/熔断快速失败）为上游失败 → 逐一退还；仅 2 次成功留存
        assertThat(get(rest, port, "/quota", user(1)).data().get("chat").get("used").asLong())
                .isEqualTo(2L);
    }
}
