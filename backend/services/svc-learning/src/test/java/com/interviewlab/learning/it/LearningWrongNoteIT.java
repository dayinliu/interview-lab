package com.interviewlab.learning.it;

import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.LearningServiceApplication;
import com.interviewlab.learning.entity.LearnRecord;
import com.interviewlab.learning.entity.WrongBook;
import com.interviewlab.learning.mapper.LearnRecordMapper;
import com.interviewlab.learning.mapper.NoteMapper;
import com.interviewlab.learning.mapper.WrongBookMapper;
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

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 错题本与笔记 IT（L8~L10/L11~L13 + D3 回归，06 §2/§7 M3 门禁）：
 * D3 移出错题事务内两表一致（resolved=1 + learn_record.status=1/learned_at）、
 * markLearned=false 仅移出、重复加错 L4102、笔记 upsert/幂等删。
 * 跨服务桩：HTTP 级 StubBankServer（真实 Feign 栈）。
 */
@SpringBootTest(classes = LearningServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-learn-tables.sql")
class LearningWrongNoteIT extends LearningITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private WrongBookMapper wrongBookMapper;

    @Autowired
    private LearnRecordMapper learnRecordMapper;

    @Autowired
    private NoteMapper noteMapper;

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
        return new QuestionSnapDTO(id, title, difficulty, position, 12L, "并发", 1);
    }

    @Test
    void l9_wrong_should_reject_duplicate_and_sync_learn_record() {
        BANK.putSnap(snap(202, "volatile 可见性", 2, "java"));

        // L9 加错 → 落库 + learn_record.status=2（readCount 不受 D1 影响）
        Resp add = send(rest, port, "POST", "/wrong/202", user(1), null);
        assertThat(add.status()).isEqualTo(200);
        WrongBook wrong = wrongBookMapper.selectList(null).get(0);
        assertThat(wrong.getWrongCount()).isEqualTo(1);
        assertThat(wrong.getResolved()).isZero();
        LearnRecord record = learnRecordMapper.selectList(null).get(0);
        assertThat(record.getStatus()).isEqualTo(2);
        assertThat(record.getReadCount()).isZero();

        // 未解决重复加错 → 409 L4102
        Resp duplicate = send(rest, port, "POST", "/wrong/202", user(1), null);
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.codeText()).isEqualTo("L4102");

        // bank 降级写路径 fail-fast → 503 G5301（HTTP 桩 503 模拟）
        BANK.setDegraded(true);
        Resp degraded = send(rest, port, "POST", "/wrong/203", user(1), null);
        assertThat(degraded.status()).isEqualTo(503);
        assertThat(degraded.codeText()).isEqualTo("G5301");
        BANK.setDegraded(false);

        // L8 列表：默认 resolved=0 命中；resolved=1 为空
        Resp open = get(rest, port, "/wrong?page=1&size=10", user(1));
        assertThat(open.status()).isEqualTo(200);
        assertThat(open.data().get("total").asLong()).isEqualTo(1);
        assertThat(open.data().get("list").get(0).get("title").asText()).isEqualTo("volatile 可见性");
        Resp resolvedPage = get(rest, port, "/wrong?page=1&size=10&resolved=1", user(1));
        assertThat(resolvedPage.data().get("total").asLong()).isZero();
    }

    @Test
    void l10_markLearned_true_must_keep_two_tables_consistent_d3_regression() {
        // 铺底：加错（learn_record.status=2）
        BANK.putSnap(snap(202, "volatile 可见性", 2, "java"));
        send(rest, port, "POST", "/wrong/202", user(1), null);

        // D3 回归（M3 门禁）：markLearned=true 同事务 resolved=1 + learn_record.status=1/learned_at
        Resp remove = delete(rest, port, "/wrong/202?markLearned=true", user(1));
        assertThat(remove.status()).isEqualTo(200);
        WrongBook wrong = wrongBookMapper.selectList(null).get(0);
        assertThat(wrong.getResolved()).as("D3：错题标记已解决").isEqualTo(1);
        LearnRecord record = learnRecordMapper.selectList(null).get(0);
        assertThat(record.getStatus()).as("D3：learn_record 同步已掌握").isEqualTo(1);
        assertThat(record.getLearnedAt()).as("D3：learned_at 落值").isNotNull();

        // 再加错（已解决题）→ 重开：resolved=0、wrong_count+1
        BANK.putSnap(snap(202, "volatile 可见性", 2, "java"));
        send(rest, port, "POST", "/wrong/202", user(1), null);
        wrong = wrongBookMapper.selectList(null).get(0);
        assertThat(wrong.getResolved()).isZero();
        assertThat(wrong.getWrongCount()).isEqualTo(2);
    }

    @Test
    void l10_markLearned_false_must_remove_only() {
        BANK.putSnap(snap(202, "volatile 可见性", 2, "java"));
        send(rest, port, "POST", "/wrong/202", user(1), null);

        // markLearned=false：仅移出（物理删），learn_record 不动
        Resp remove = delete(rest, port, "/wrong/202?markLearned=false", user(1));
        assertThat(remove.status()).isEqualTo(200);
        assertThat(wrongBookMapper.selectCount(null)).as("仅移出：行物理删除").isZero();
        LearnRecord record = learnRecordMapper.selectList(null).get(0);
        assertThat(record.getStatus()).as("仅移出：learn_record 保持待复习").isEqualTo(2);
        assertThat(record.getLearnedAt()).isNull();

        // 幂等：再移出不存在的 → 200
        assertThat(delete(rest, port, "/wrong/202?markLearned=false", user(1)).status()).isEqualTo(200);
    }

    @Test
    void l11_l12_l13_notes_should_upsert_list_and_idempotent_delete() {
        BANK.putSnap(snap(201, "HashMap 底层原理", 2, "java"));

        // L11 无笔记 → 404 L3101
        Resp missing = get(rest, port, "/notes?questionId=201", user(1));
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("L3101");

        // L12 保存 → {noteId}；再存 → upsert 同一篇
        Resp save1 = send(rest, port, "PUT", "/notes/201", user(1), Map.of("content", "第一版"));
        assertThat(save1.status()).isEqualTo(200);
        long noteId = save1.data().get("noteId").asLong();
        Resp save2 = send(rest, port, "PUT", "/notes/201", user(1), Map.of("content", "第二版要点"));
        assertThat(save2.data().get("noteId").asLong()).isEqualTo(noteId);
        assertThat(noteMapper.selectCount(null)).isEqualTo(1);
        assertThat(noteMapper.selectList(null).get(0).getContent()).isEqualTo("第二版要点");

        // L11 单题：{noteId,content,updatedAt}
        Resp single = get(rest, port, "/notes?questionId=201", user(1));
        assertThat(single.status()).isEqualTo(200);
        assertThat(single.data().get("noteId").asLong()).isEqualTo(noteId);
        assertThat(single.data().get("content").asText()).isEqualTo("第二版要点");
        assertThat(single.data().get("updatedAt").asText()).contains("-");

        // L11 列表分页
        BANK.putSnap(snap(203, "线程池参数", 3, "java"));
        send(rest, port, "PUT", "/notes/203", user(1), Map.of("content", "另一题笔记"));
        Resp list = get(rest, port, "/notes?page=1&size=1", user(1));
        assertThat(list.data().get("total").asLong()).isEqualTo(2);
        assertThat(list.data().get("list").size()).isEqualTo(1);

        // 内容超长 → G0101（Bean Validation ≤5000）
        String over5000 = "x".repeat(5001);
        Resp tooLong = send(rest, port, "PUT", "/notes/201", user(1), Map.of("content", over5000));
        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(tooLong.codeText()).isEqualTo("G0101");

        // L13 删除 → 幂等
        assertThat(delete(rest, port, "/notes/201", user(1)).status()).isEqualTo(200);
        assertThat(delete(rest, port, "/notes/201", user(1)).status()).isEqualTo(200);
        assertThat(noteMapper.selectCount(null)).isEqualTo(1);
    }
}
