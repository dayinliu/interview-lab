package com.interviewlab.learning.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.api.contract.dto.QuestionBriefDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.LearningServiceApplication;
import com.interviewlab.learning.entity.LearnRecord;
import com.interviewlab.learning.mapper.FavoriteMapper;
import com.interviewlab.learning.mapper.LearnRecordMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 收藏与学习进度 IT（L2~L4/L5~L7/L20 + D1/D2 回归，06 §2/§7 M3 门禁）：
 * 重复收藏 409 L4101、下架题 B3101、bank 降级 fail-fast G5301、
 * D1 改状态不增 readCount、D2 收藏分页第 2 页可见、L20 个人学习态、
 * L1 learned/reviewing 经 HTTP 级 briefs 桩富化完整字段。
 */
@SpringBootTest(classes = LearningServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-learn-tables.sql")
class LearningFavoriteRecordIT extends LearningITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private FavoriteMapper favoriteMapper;

    @Autowired
    private LearnRecordMapper learnRecordMapper;

    /** HTTP 级 svc-bank 桩（本机等效，JDK HttpServer；真实 Feign 栈打桩）。 */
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
    }

    private static QuestionSnapDTO snap(long id, String title, int difficulty, String position) {
        return new QuestionSnapDTO(id, title, difficulty, position, 11L, "集合", 1);
    }

    private static QuestionBriefDTO brief(long id, String title, int difficulty, String position,
                                          String categorySlug, int viewCount) {
        return new QuestionBriefDTO(id, title, difficulty, 1,
                List.of("集合类", "面试高频"), List.of("企业A"), position,
                categorySlug, "hashmap", viewCount);
    }

    @Test
    void l3_l4_favorite_should_snapshot_reject_duplicate_and_be_idempotent() {
        BANK.putSnap(snap(201, "HashMap 底层原理", 2, "java"));

        // L3 收藏 → 200 + 落库含 bank 快照（真实 Feign HTTP 桩取数）
        Resp add = send(rest, port, "POST", "/favorites/201", user(1), null);
        assertThat(add.status()).isEqualTo(200);
        assertThat(favoriteMapper.selectCount(null)).isEqualTo(1);
        var row = favoriteMapper.selectList(null).get(0);
        assertThat(row.getQTitle()).isEqualTo("HashMap 底层原理");
        assertThat(row.getPositionCode()).isEqualTo("java");
        assertThat(row.getQDifficulty()).isEqualTo(2);

        // 重复收藏 → 409 L4101
        Resp duplicate = send(rest, port, "POST", "/favorites/201", user(1), null);
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.codeText()).isEqualTo("L4101");
        assertThat(favoriteMapper.selectCount(null)).isEqualTo(1);

        // bank 降级（HTTP 桩 503+G5301 envelope，写路径 fail-fast）→ 503 G5301，不落脏数据
        BANK.setDegraded(true);
        Resp degraded = send(rest, port, "POST", "/favorites/202", user(1), null);
        assertThat(degraded.status()).isEqualTo(503);
        assertThat(degraded.codeText()).isEqualTo("G5301");
        assertThat(favoriteMapper.selectCount(null)).isEqualTo(1);
        BANK.setDegraded(false);

        // 题目不存在/下架（B31 无返回）→ 404 B3101
        Resp missing = send(rest, port, "POST", "/favorites/999", user(1), null);
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("B3101");

        // L4 取消 → 幂等成功；再取消也 200
        assertThat(delete(rest, port, "/favorites/201", user(1)).status()).isEqualTo(200);
        assertThat(delete(rest, port, "/favorites/201", user(1)).status()).isEqualTo(200);
        assertThat(favoriteMapper.selectCount(null)).isZero();
    }

    @Test
    void l2_favorite_page_should_support_second_page_d2_regression() {
        BANK.putSnapAll(
                snap(201, "题一", 1, "java"),
                snap(202, "题二", 2, "java"),
                snap(203, "题三", 3, "frontend"));
        for (long qid : new long[]{201, 202, 203}) {
            assertThat(send(rest, port, "POST", "/favorites/" + qid, user(1), null).status()).isEqualTo(200);
        }
        // 第 1 页 size=2 → 2 条，total=3
        Resp page1 = get(rest, port, "/favorites?page=1&size=2", user(1));
        assertThat(page1.status()).isEqualTo(200);
        assertThat(page1.data().get("total").asLong()).isEqualTo(3);
        assertThat(page1.data().get("list").size()).isEqualTo(2);
        // D2 回归：第 2 页可见（created_at 同秒由 id 兜底排序，不丢行）
        Resp page2 = get(rest, port, "/favorites?page=2&size=2", user(1));
        assertThat(page2.status()).isEqualTo(200);
        assertThat(page2.data().get("list").size()).isEqualTo(1);
        assertThat(page2.data().get("total").asLong()).isEqualTo(3);
        // position 过滤（快照）
        Resp javaOnly = get(rest, port, "/favorites?page=1&size=10&position=frontend", user(1));
        assertThat(javaOnly.data().get("total").asLong()).isEqualTo(1);
        assertThat(javaOnly.data().get("list").get(0).get("title").asText()).isEqualTo("题三");
        // VO 契约字段
        assertThat(page1.data().get("list").get(0).has("favoritedAt")).isTrue();
        assertThat(page1.data().get("list").get(0).has("questionId")).isTrue();
    }

    @Test
    void l6_l7_l20_records_should_guard_d1_readcount_and_state() {
        BANK.putSnap(snap(201, "HashMap 底层原理", 2, "java"));

        // L7 首次阅读：建记录 status=0 readCount=1；再读 → 2
        Resp read1 = send(rest, port, "POST", "/records/201/read", user(1), null);
        assertThat(read1.status()).isEqualTo(200);
        assertThat(read1.data().get("readCount").asInt()).isEqualTo(1);
        Resp read2 = send(rest, port, "POST", "/records/201/read", user(1), null);
        assertThat(read2.data().get("readCount").asInt()).isEqualTo(2);
        LearnRecord record = learnRecordMapper.selectList(null).get(0);
        assertThat(record.getReadCount()).isEqualTo(2);
        assertThat(record.getStatus()).isZero();

        // D1 回归（M3 门禁）：L6 改状态绝不增 readCount
        Resp markLearned = send(rest, port, "PUT", "/records/201", user(1),
                java.util.Map.of("status", 1));
        assertThat(markLearned.status()).isEqualTo(200);
        record = learnRecordMapper.selectList(null).get(0);
        assertThat(record.getStatus()).isEqualTo(1);
        assertThat(record.getReadCount()).as("D1：改状态后 readCount 不变").isEqualTo(2);
        assertThat(record.getLearnedAt()).isNotNull();

        // 非法状态 → L1101；bank 降级写路径 → G5301
        Resp badStatus = send(rest, port, "PUT", "/records/201", user(1),
                java.util.Map.of("status", 9));
        assertThat(badStatus.status()).isEqualTo(400);
        assertThat(badStatus.codeText()).isEqualTo("L1101");
        BANK.setDegraded(true);
        Resp degradedWrite = send(rest, port, "PUT", "/records/201", user(1),
                java.util.Map.of("status", 2));
        assertThat(degradedWrite.status()).isEqualTo(503);
        assertThat(degradedWrite.codeText()).isEqualTo("G5301");
        BANK.setDegraded(false);

        // L5 记录分页（status=1 过滤）
        Resp records = get(rest, port, "/records?page=1&size=10&status=1", user(1));
        assertThat(records.status()).isEqualTo(200);
        assertThat(records.data().get("total").asLong()).isEqualTo(1);
        assertThat(records.data().get("list").get(0).get("readCount").asInt()).isEqualTo(2);

        // L20 个人学习态（bank 零依赖）
        BANK.putSnap(snap(201, "HashMap 底层原理", 2, "java"));
        send(rest, port, "POST", "/favorites/201", user(1), null);
        send(rest, port, "PUT", "/notes/201", user(1), java.util.Map.of("content", "要点"));
        Resp state = get(rest, port, "/questions/201/state", user(1));
        assertThat(state.status()).isEqualTo(200);
        assertThat(state.data().get("status").asInt()).isEqualTo(1);
        assertThat(state.data().get("readCount").asInt()).isEqualTo(2);
        assertThat(state.data().get("favorited").asBoolean()).isTrue();
        assertThat(state.data().get("inWrongBook").asBoolean()).isFalse();
        assertThat(state.data().get("hasNote").asBoolean()).isTrue();
    }

    /**
     * rev-arch F6 / rev-sec C2 L7 原子计数回归：并发阅读不丢计数（原子
     * {@code read_count=read_count+1}，读-改-写实现会丢更新）；L6 与 L7 交错时
     * 计数不被整行回写覆盖（L6 显式列更新，D1 的并发级保证）。
     */
    @Test
    void l7_concurrent_reads_should_keep_exact_counts_and_survive_l6_interleaving() throws Exception {
        BANK.putSnap(snap(401L, "并发读题", 2, "java"));

        int threads = 4;
        int perThread = 5;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            // 20 次并发阅读（4 线程 × 5 次）：返回值读回单调、终态精确 20
            java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(threads);
            java.util.concurrent.CountDownLatch fire = new java.util.concurrent.CountDownLatch(1);
            java.util.List<java.util.concurrent.Future<java.util.List<Resp>>> futures =
                    new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    fire.await();
                    java.util.List<Resp> results = new java.util.ArrayList<>();
                    for (int i = 0; i < perThread; i++) {
                        results.add(send(rest, port, "POST", "/records/401/read", user(1), null));
                    }
                    return results;
                }));
            }
            ready.await();
            fire.countDown();
            int maxSeen = 0;
            for (java.util.concurrent.Future<java.util.List<Resp>> future : futures) {
                for (Resp r : future.get()) {
                    assertThat(r.status()).isEqualTo(200);
                    maxSeen = Math.max(maxSeen, r.data().get("readCount").asInt());
                }
            }
            assertThat(maxSeen).as("并发阅读返回计数无重复无跳跃（无丢更新）")
                    .isEqualTo(threads * perThread);
            LearnRecord record = learnRecordMapper.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<LearnRecord>()
                            .eq(LearnRecord::getUserId, 1L)
                            .eq(LearnRecord::getQuestionId, 401L));
            assertThat(record.getReadCount()).as("终态 readCount 精确").isEqualTo(20);

            // L6 改状态 ×5 与 L7 阅读 ×5 并发交错：计数精确 25、状态=2（互不覆盖）
            java.util.concurrent.CountDownLatch ready2 = new java.util.concurrent.CountDownLatch(2);
            java.util.concurrent.CountDownLatch fire2 = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Future<Object> l6 = pool.submit(() -> {
                ready2.countDown();
                fire2.await();
                for (int i = 0; i < 5; i++) {
                    send(rest, port, "PUT", "/records/401", user(1), java.util.Map.of("status", 2));
                }
                return null;
            });
            java.util.concurrent.Future<Object> l7 = pool.submit(() -> {
                ready2.countDown();
                fire2.await();
                for (int i = 0; i < 5; i++) {
                    send(rest, port, "POST", "/records/401/read", user(1), null);
                }
                return null;
            });
            ready2.await();
            fire2.countDown();
            l6.get();
            l7.get();

            LearnRecord after = learnRecordMapper.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<LearnRecord>()
                            .eq(LearnRecord::getUserId, 1L)
                            .eq(LearnRecord::getQuestionId, 401L));
            assertThat(after.getReadCount())
                    .as("L6/L7 交错不覆盖计数（显式列更新，D1 并发级保证）").isEqualTo(25);
            assertThat(after.getStatus()).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void l1_learned_should_enrich_full_brief_fields_via_http_stub() {
        // B31 快照（写路径）+ questionBriefs（L1 富化）双桩供数
        BANK.putSnap(snap(201, "快照题201", 2, "java"));
        BANK.putBrief(brief(201, "HashMap 底层原理（上架标题）", 2, "java", "collections", 128));

        assertThat(send(rest, port, "PUT", "/records/201", user(1),
                java.util.Map.of("status", 1)).status()).isEqualTo(200);

        Resp learned = get(rest, port, "/questions?page=1&size=10&learnStatus=learned", user(1));
        assertThat(learned.status()).isEqualTo(200);
        assertThat(learned.data().get("total").asLong()).isEqualTo(1);
        JsonNode item = learned.data().get("list").get(0);
        assertThat(item.get("learnStatus").asText()).isEqualTo("learned");
        // 完整简要字段（questionBriefs 数据面，非 B31 子集）
        assertThat(item.get("title").asText()).isEqualTo("HashMap 底层原理（上架标题）");
        assertThat(item.get("frequency").asInt()).isEqualTo(1);
        assertThat(item.get("tags").get(0).asText()).isEqualTo("集合类");
        assertThat(item.get("enterpriseTags").get(0).asText()).isEqualTo("企业A");
        assertThat(item.get("categorySlug").asText()).isEqualTo("collections");
        assertThat(item.get("knowledgeSlug").asText()).isEqualTo("hashmap");
        assertThat(item.get("viewCount").asInt()).isEqualTo(128);

        // bank 降级 → 本地快照降级渲染（title=快照，简要字段如实 null），200 可用
        BANK.setDegraded(true);
        Resp degraded = get(rest, port, "/questions?page=1&size=10&learnStatus=learned", user(1));
        assertThat(degraded.status()).isEqualTo(200);
        assertThat(degraded.data().get("total").asLong()).isEqualTo(1);
        JsonNode fallback = degraded.data().get("list").get(0);
        assertThat(fallback.get("title").asText()).isEqualTo("快照题201");
        assertThat(fallback.get("categorySlug").isNull()).isTrue();
    }

    @Test
    void l1_learned_category_slug_filter_with_accurate_total() {
        BANK.putSnapAll(snap(201, "快照201", 2, "java"), snap(202, "快照202", 2, "java"));
        BANK.putBriefAll(
                brief(201, "题201", 2, "java", "collections", 1),
                brief(202, "题202", 2, "java", "concurrent", 2));
        send(rest, port, "PUT", "/records/201", user(1), java.util.Map.of("status", 1));
        send(rest, port, "PUT", "/records/202", user(1), java.util.Map.of("status", 1));

        // category 过滤先于分页：仅命中 collections → total=1（非当前页推断）
        Resp filtered = get(rest, port,
                "/questions?page=1&size=10&learnStatus=learned&category=concurrent", user(1));
        assertThat(filtered.status()).isEqualTo(200);
        assertThat(filtered.data().get("total").asLong()).isEqualTo(1);
        assertThat(filtered.data().get("list").get(0).get("id").asLong()).isEqualTo(202);
    }
}
