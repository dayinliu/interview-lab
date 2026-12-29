package com.interviewlab.bank.it;

import com.interviewlab.bank.BankServiceApplication;
import com.interviewlab.bank.service.ImportService;
import com.interviewlab.bank.service.ImportBatchLock;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.interviewlab.common.security.UserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B18 导入互斥 IT（07 §3.4 冻结并发语义的真实并发验证，rev F1/S1 收口）：
 *
 * <ul>
 *   <li>受控交错：T1 经真实事务（TransactionTemplate + v2t_bank）持有互斥锁后在文件读取处
 *       阻塞（门闩注入）；T2 经 HTTP 发起第二个导入——<b>快速拒绝</b> 409 B4102，
 *       无需等 T1 事务终结；</li>
 *   <li>无重复：并发窗口内题目表零写入（不产生双批次并行执行）；</li>
 *   <li>失败后释放：T1 中途回滚（事务终结）→ 锁即时可复得 → 后续导入成功，
 *       且批次表无 status=0 残留；</li>
 *   <li>提交后释放：T1 正常 commit（行可见）→ 锁释放 → 重放请求成功且全 skip。</li>
 * </ul>
 */
@SpringBootTest(classes = BankServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-bank-tables.sql", "/sql/seed-bank-taxonomy.sql"})
class BankImportConcurrencyIT extends BankITSupport {

    private static final UserPrincipal ADMIN = new UserPrincipal(ADMIN_ID, "admin", "ADMIN");

    @LocalServerPort
    private int port;

    @Autowired
    private ImportService importService;

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
    }

    /**
     * 受控交错文件：首个 {@code getOriginalFilename()}（doImport 内 selectCount 之后的
     * 首个文件访问点，位于任何 try-catch 之外）先通知「已持锁且事务已开启」，再等待放行。
     * {@code failAfterRelease} 决定放行后回滚（抛 RuntimeException）或继续提交。
     * （不能阻塞在 getBytes：该调用在 F1 解析 try-catch 内，异常会被当作 G0102 吞掉。）
     */
    private static final class BlockingFile implements MultipartFile {
        private final String name;
        private final CountDownLatch entered;
        private final CountDownLatch proceed;
        private final AtomicReference<String> contentRef;
        private final boolean failAfterRelease;

        BlockingFile(String name, CountDownLatch entered, CountDownLatch proceed,
                     AtomicReference<String> contentRef, boolean failAfterRelease) {
            this.name = name;
            this.entered = entered;
            this.proceed = proceed;
            this.contentRef = contentRef;
            this.failAfterRelease = failAfterRelease;
        }

        @Override
        public String getName() {
            return "files[]";
        }

        @Override
        public String getOriginalFilename() {
            entered.countDown();   // 已持锁且事务已开启（selectCount 已执行）
            try {
                if (!proceed.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("proceed latch timeout");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            }
            if (failAfterRelease) {
                throw new IllegalStateException("boom: 回滚路径");   // RuntimeException → 事务回滚
            }
            return name;
        }

        @Override
        public String getContentType() {
            return "application/json";
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public long getSize() {
            return contentRef.get().getBytes(StandardCharsets.UTF_8).length;
        }

        @Override
        public byte[] getBytes() throws IOException {
            return contentRef.get().getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public InputStream getInputStream() throws IOException {
            return new ByteArrayInputStream(getBytes());
        }

        @Override
        public void transferTo(File dest) throws IOException {
            Files.write(dest.toPath(), getBytes());
        }
    }

    /** T1 在独立线程经真实服务层（真实事务）执行导入。 */
    private Thread startBlockingImport(BlockingFile file, AtomicReference<Throwable> error) {
        Thread worker = new Thread(() -> {
            try {
                importService.importFiles(List.of(file), false, ADMIN);
            } catch (Throwable t) {
                error.set(t);
            }
        }, "import-t1");
        worker.start();
        return worker;
    }

    @Test
    void second_request_should_reject_409_and_lock_releases_after_rollback() throws Exception {
        String validBody = sample("d4-mutate-base.json");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        AtomicReference<String> content = new AtomicReference<>(validBody);
        AtomicReference<Throwable> t1Error = new AtomicReference<>();

        // T1：持锁 + 事务开启后阻塞（稍后放行并抛错 → 回滚）
        Thread t1 = startBlockingImport(
                new BlockingFile("t1-rollback.json", entered, proceed, content, true), t1Error);
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();

        // T2：并发第二请求快速拒绝 → 409 B4102（不等待 T1 事务终结）
        Resp rejected = importFiles(rest, port,
                Map.of("t2.json", sample("d4-mutate-updated.json")), false);
        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.codeText()).isEqualTo("B4102");

        // 并发窗口内零写入（无双批次并行执行、无重复）
        assertThat(questionCount()).isZero();

        // 放行 T1 → 抛错 → 事务回滚 → finally 释放锁
        proceed.countDown();
        t1.join(15000);
        assertThat(t1.isAlive()).as("T1 应已结束").isFalse();
        assertThat(t1Error.get()).isInstanceOf(IllegalStateException.class).hasMessage("boom: 回滚路径");

        // 失败后释放：锁可复得；无回滚残留（question 零行、批次全为已完成态）
        Resp after = importFiles(rest, port,
                Map.of("d4-mutate-base.json", sample("d4-mutate-base.json")), false);
        assertThat(after.status()).isEqualTo(200);
        assertThat(after.data().get("inserted").asInt()).isEqualTo(1);
        Resp batches = get(rest, port, "/admin/import/batches?page=1&size=50", admin());
        for (var row : batches.data().get("list")) {
            assertThat(row.get("status").asInt()).isEqualTo(1);
        }
        assertThat(questionCount()).isEqualTo(1);
    }

    @Test
    void lock_should_release_after_commit_and_replay_skips_all() throws Exception {
        String validBody = sample("d4-mutate-base.json");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        AtomicReference<String> content = new AtomicReference<>(validBody);
        AtomicReference<Throwable> t1Error = new AtomicReference<>();

        // T1：持锁阻塞 → 放行后正常完成（提交）
        Thread t1 = startBlockingImport(
                new BlockingFile("t1-commit.json", entered, proceed, content, false), t1Error);
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();

        // T2：T1 提交前被快速拒绝 → 409 B4102
        Resp rejected = importFiles(rest, port,
                Map.of("t2.json", sample("d4-mutate-updated.json")), false);
        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.codeText()).isEqualTo("B4102");

        proceed.countDown();
        t1.join(15000);
        assertThat(t1Error.get()).as("T1 应成功提交: %s", t1Error.get()).isNull();

        // 提交后释放：行已可见（T1 落库 1 题）且锁可复得 → 重放全 skip（覆盖提交路径）
        Resp replay = importFiles(rest, port,
                Map.of("d4-mutate-base.json", sample("d4-mutate-base.json")), false);
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.data().get("skipped").asInt()).isEqualTo(1);
        assertThat(replay.data().get("inserted").asInt()).isZero();
        assertThat(questionCount()).isEqualTo(1);
    }

    @Test
    void lost_lease_rolls_back_prior_writes_without_deleting_successor_lock() throws Exception {
        var redis = context.getBean(StringRedisTemplate.class);
        var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        var lock = context.getBean(ImportBatchLock.class);
        String successor = java.util.UUID.randomUUID().toString();
        var first = new MockMultipartFile("files[]", "first.json", "application/json",
                sample("d4-mutate-base.json").getBytes(StandardCharsets.UTF_8));
        var second = new MockMultipartFile("files[]", "second.json", "application/json",
                sample("d4-mutate-updated.json").getBytes(StandardCharsets.UTF_8)) {
            @Override
            public byte[] getBytes() throws IOException {
                // 同一事务已写入首题和批次，模拟租约到期后另一实例取得锁。
                assertThat(questionCount()).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM import_batch WHERE status=0",
                        Integer.class)).isEqualTo(1);
                redis.opsForValue().set(ImportBatchLock.LOCK_KEY, successor, java.time.Duration.ofMinutes(1));
                return super.getBytes();
            }
        };
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                    () -> importService.importFiles(List.of(first, second), false, ADMIN))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B4102);
            assertThat(redis.opsForValue().get(ImportBatchLock.LOCK_KEY)).isEqualTo(successor);
            assertThat(questionCount()).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM import_batch", Integer.class)).isZero();
        } finally {
            lock.release(successor);
        }
    }

    private int questionCount() {
        var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        return jdbc.queryForObject("SELECT COUNT(*) FROM question", Integer.class);
    }

    @Autowired
    private org.springframework.context.ApplicationContext context;
}
