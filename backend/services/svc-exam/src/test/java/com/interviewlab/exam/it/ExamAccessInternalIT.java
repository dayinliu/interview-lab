package com.interviewlab.exam.it;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.PositionSnapDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.exam.ExamServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 访问控制 / internal 边界 / E13 E14 / 并发开考 IT（05 §2 矩阵 + 02 §6 边界 + E4102 并发防线）。
 * 跨服务桩：HTTP 级 StubBankServer（真实 Feign 栈）。
 */
@SpringBootTest(classes = ExamServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-exam-tables.sql")
class ExamAccessInternalIT extends ExamITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;

    @Autowired
    private com.interviewlab.exam.mapper.ExamAttemptMapper examAttemptMapper;

    @Autowired
    private com.interviewlab.exam.mapper.AttemptAnswerMapper attemptAnswerMapper;

    @MockBean
    private OpsAuditInternalClient opsAuditInternalClient;

    private static final StubBankServer BANK = StubBankServer.start();

    @DynamicPropertySource
    static void feignStubUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.openfeign.client.config.bankInternalClient.url",
                () -> "http://127.0.0.1:" + BANK.port());
    }

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
        BANK.reset();
        BANK.setPositions(new PositionSnapDTO(1L, "java", 1));
        stubAuditOk(opsAuditInternalClient);
        // 开考互斥锁复位（键=userId 单键，rev-arch F2 修复口径）
        stringRedisTemplate.delete("v2:exam:attempt:start:1");
        stringRedisTemplate.delete("v2:exam:attempt:start:2");
    }

    private static QuestionSnapDTO snap(long id, String title) {
        return new QuestionSnapDTO(id, title, 2, "java", 11L, "集合", 1);
    }

    private long createPaper(int count) {
        QuestionSnapDTO[] snaps = new QuestionSnapDTO[count];
        for (int i = 0; i < count; i++) {
            snaps[i] = snap(i + 1, "题" + (i + 1));
        }
        BANK.putSnapAll(snaps);
        Resp created = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "并发卷", "positionId", 1, "mode", "RANDOM",
                        "config", Map.of("durationMin", 30,
                                "items", List.of(Map.of("categoryId", 11, "count", count)))));
        assertThat(created.status()).isEqualTo(200);
        return created.data().get("id").asLong();
    }

    @Test
    void user_endpoints_must_reject_anonymous_with_g0201() {
        for (String path : new String[]{"/papers?page=1&size=10", "/attempts?page=1&size=10"}) {
            Resp resp = get(rest, port, path, anon());
            assertThat(resp.status()).as("匿名 %s 应 401", path).isEqualTo(401);
            assertThat(resp.codeText()).isEqualTo("G0201");
        }
        Resp write = send(rest, port, "POST", "/papers/1/attempts", anon(), null);
        assertThat(write.status()).isEqualTo(401);
        assertThat(write.codeText()).isEqualTo("G0201");
    }

    @Test
    void internal_endpoints_must_be_reachable_without_headers_and_reject_external_forward() {
        Resp summary = get(rest, port, "/internal/exam/stats/summary", anon());
        assertThat(summary.status()).isEqualTo(200);

        HttpHeaders external = new HttpHeaders();
        external.set("X-Forwarded-For", "1.2.3.4");
        Resp blocked = get(rest, port, "/internal/exam/stats/summary", external);
        assertThat(blocked.status()).isEqualTo(403);
        assertThat(blocked.codeText()).isEqualTo("O2101");
    }

    @Test
    void e13_e14_internal_stats_should_aggregate_and_guard_days() {
        // 铺底：建卷 + 2 场（1 场进行中、1 场已交卷，user1/user2）
        long paperId = createPaper(2);
        Resp start1 = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        assertThat(start1.status()).isEqualTo(200);
        send(rest, port, "POST", "/attempts/" + start1.data().get("attemptId").asLong()
                + "/submit", user(1), null);
        Resp start2 = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(2), null);
        assertThat(start2.status()).isEqualTo(200);

        Resp summary = get(rest, port, "/internal/exam/stats/summary", anon());
        assertThat(summary.status()).isEqualTo(200);
        assertThat(summary.data().get("attemptTotal").asLong()).isEqualTo(2);
        assertThat(summary.data().get("todayAttempts").asLong()).isEqualTo(2);
        assertThat(summary.data().get("ongoingCount").asLong()).isEqualTo(1);

        // E14 趋势：今日 2 场（0 填充连续序列）
        Resp trend = get(rest, port, "/internal/exam/stats/trend?days=3", anon());
        assertThat(trend.status()).isEqualTo(200);
        assertThat(trend.data().size()).isEqualTo(3);
        assertThat(trend.data().get(2).get("examAttempts").asLong()).isEqualTo(2);
        assertThat(trend.data().get(0).get("examAttempts").asLong()).isZero();

        // days 越界 → G0101
        Resp tooMany = get(rest, port, "/internal/exam/stats/trend?days=91", anon());
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(tooMany.codeText()).isEqualTo("G0101");
    }

    @Test
    void concurrent_start_must_allow_exactly_one_attempt_e4102() throws Exception {
        long paperId = createPaper(1);

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch fire = new CountDownLatch(1);
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();

        try {
            List<Future<Resp>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    fire.await();
                    return send(rest, port, "POST", "/papers/" + paperId + "/attempts",
                            user(1), null);
                }));
            }
            ready.await();
            fire.countDown();
            for (Future<Resp> future : futures) {
                Resp resp = future.get();
                if (resp.status() == 200) {
                    okCount.incrementAndGet();
                } else if (resp.status() == 409 && "E4102".equals(resp.codeText())) {
                    conflictCount.incrementAndGet();
                } else {
                    throw new IllegalStateException("意外响应: " + resp.status() + " " + resp.body());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(okCount.get()).as("并发开考仅一场成功").isEqualTo(1);
        assertThat(conflictCount.get()).as("其余并发展开 409 E4102").isEqualTo(1);
        assertThat(stringRedisTemplate.hasKey("v2:exam:attempt:start:1"))
                .as("开考事务完成后互斥锁已释放（afterCompletion）").isFalse();
    }

    /**
     * rev-arch F2 跨卷并发回归：锁键=userId 单键后，同用户并发开<b>不同卷</b>同样互斥
     * （旧实现 userId:paperId 双请求走不同锁，双双通过 DB 复查产生双 ONGOING）。
     */
    @Test
    void concurrent_start_on_different_papers_must_still_conflict_e4102() throws Exception {
        long paperA = createPaper(1);
        long paperB = createPaper(1);

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch fire = new CountDownLatch(1);
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();

        try {
            List<Future<Resp>> futures = List.of(
                    pool.submit(() -> {
                        ready.countDown();
                        fire.await();
                        return send(rest, port, "POST", "/papers/" + paperA + "/attempts",
                                user(1), null);
                    }),
                    pool.submit(() -> {
                        ready.countDown();
                        fire.await();
                        return send(rest, port, "POST", "/papers/" + paperB + "/attempts",
                                user(1), null);
                    }));
            ready.await();
            fire.countDown();
            for (Future<Resp> future : futures) {
                Resp resp = future.get();
                if (resp.status() == 200) {
                    okCount.incrementAndGet();
                } else if (resp.status() == 409 && "E4102".equals(resp.codeText())) {
                    conflictCount.incrementAndGet();
                } else {
                    throw new IllegalStateException("意外响应: " + resp.status() + " " + resp.body());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(okCount.get() + conflictCount.get()).isEqualTo(2);
        assertThat(okCount.get()).as("跨卷并发开考仍恰一场成功").isEqualTo(1);
        assertThat(conflictCount.get()).as("另一卷 409 E4102").isEqualTo(1);
        // DB 权威面：同用户恰一场 ONGOING（双防线终态）
        long ongoing = examAttemptMapper.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.interviewlab.exam.entity.ExamAttempt>()
                        .eq(com.interviewlab.exam.entity.ExamAttempt::getUserId, 1L)
                        .eq(com.interviewlab.exam.entity.ExamAttempt::getStatus, "ONGOING"));
        assertThat(ongoing).as("同用户仅一场进行中").isEqualTo(1L);
    }

    /** rev-qual F3 并发交卷回归：双击交卷在 attempt 行锁上串行化，恰一 200 一 409 E4101。 */
    @Test
    void concurrent_submit_must_allow_exactly_one_e4101() throws Exception {
        long paperId = createPaper(1);
        Resp start = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        long attemptId = start.data().get("attemptId").asLong();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch fire = new CountDownLatch(1);
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        try {
            List<Future<Resp>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    fire.await();
                    return send(rest, port, "POST", "/attempts/" + attemptId + "/submit",
                            user(1), null);
                }));
            }
            ready.await();
            fire.countDown();
            for (Future<Resp> future : futures) {
                Resp resp = future.get();
                if (resp.status() == 200) {
                    okCount.incrementAndGet();
                } else if (resp.status() == 409 && "E4101".equals(resp.codeText())) {
                    conflictCount.incrementAndGet();
                } else {
                    throw new IllegalStateException("意外响应: " + resp.status() + " " + resp.body());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(okCount.get()).as("并发交卷恰一成功").isEqualTo(1);
        assertThat(conflictCount.get()).as("重复交卷 409 E4101").isEqualTo(1);
        com.interviewlab.exam.entity.ExamAttempt attempt = examAttemptMapper.selectById(attemptId);
        assertThat(attempt.getStatus()).isEqualTo("SUBMITTED");
    }

    /**
     * rev-qual F3 交卷 vs 暂存竞态回归：两写操作在行锁上串行化，终态一致——
     * 暂存先获锁则两操作皆成功（作答随卷提交）；交卷先获锁则暂存 409 E4101
     * （J4「交卷后写答案 409」的并发级保证，无交卷后写入）。
     */
    @Test
    void submit_and_save_answer_race_must_serialize_without_post_submit_write() throws Exception {
        long paperId = createPaper(1);
        Resp start = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        long attemptId = start.data().get("attemptId").asLong();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch fire = new CountDownLatch(1);
        try {
            Future<Resp> saveFuture = pool.submit(() -> {
                ready.countDown();
                fire.await();
                return send(rest, port, "PUT", "/attempts/" + attemptId + "/answers/1",
                        user(1), Map.of("content", "竞态作答"));
            });
            Future<Resp> submitFuture = pool.submit(() -> {
                ready.countDown();
                fire.await();
                return send(rest, port, "POST", "/attempts/" + attemptId + "/submit",
                        user(1), null);
            });
            ready.await();
            fire.countDown();
            Resp save = saveFuture.get();
            Resp submit = submitFuture.get();

            assertThat(submit.status()).as("交卷在两序下均成功").isEqualTo(200);
            boolean saveWon = save.status() == 200;
            if (!saveWon) {
                assertThat(save.status()).as("交卷先行 → 暂存 409").isEqualTo(409);
                assertThat(save.codeText()).isEqualTo("E4101");
            }
            // 终态一致性：交卷成功后 attempt_answer 内容与「暂存是否先于交卷」一一对应
            com.interviewlab.exam.entity.AttemptAnswer answer = attemptAnswerMapper.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.interviewlab.exam.entity.AttemptAnswer>()
                            .eq(com.interviewlab.exam.entity.AttemptAnswer::getAttemptId, attemptId)
                            .eq(com.interviewlab.exam.entity.AttemptAnswer::getQuestionId, 1L));
            if (saveWon) {
                assertThat(answer.getContent()).as("暂存先获锁 → 内容随卷提交").isEqualTo("竞态作答");
            } else {
                assertThat(answer.getContent()).as("交卷先获锁 → 无交卷后写入").isNull();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
