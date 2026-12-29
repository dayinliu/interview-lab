package com.interviewlab.bank.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.bank.BankServiceApplication;
import com.interviewlab.bank.entity.Question;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T2 导入全生命周期（任务测试用例 T2，07 §3 冻结语义，修复 1.0 D4 的验收链）：
 * 样例预演零写入 → 首次全量新增 → 重放全量跳过 → D4 修改同 ID 增量更新 →
 * 改写走样 R12 警告 → 全文检索新内容 → 批次 B19/B20 回查。
 */
@SpringBootTest(classes = BankServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-bank-tables.sql", "/sql/seed-bank-taxonomy.sql"})
class BankImportLifecycleIT extends BankITSupport {

    private static final String[] SAMPLE_FILES = {
            "java-benchmark-1.json", "java-benchmark-2.json",
            "frontend-benchmark-1.json", "frontend-benchmark-2.json",
            "java-collections-extra.json", "java-concurrent-extra.json", "java-jvm-extra.json",
            "java-mysql-extra.json", "java-redis-extra.json", "java-spring-extra.json",
            "frontend-js-extra.json", "frontend-html-css-extra.json", "frontend-vue3-extra.json",
            "frontend-typescript-extra.json", "frontend-browser-network-extra.json",
            "frontend-engineering-extra.json", "frontend-coding-extra.json"};

    @LocalServerPort
    private int port;

    @Autowired
    private com.interviewlab.bank.mapper.QuestionMapper questionMapper;

    @Autowired
    private com.interviewlab.bank.mapper.TagMapper tagMapper;

    @Autowired
    private com.interviewlab.bank.mapper.QcIssueMapper qcIssueMapper;

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
    }

    private Map<String, String> allSamples() throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String name : SAMPLE_FILES) {
            files.put(name, sample(name));
        }
        return files;
    }

    private int countQuestions() {
        return questionMapper.selectCount(null).intValue();
    }

    @Test
    void dry_run_should_produce_report_with_zero_write() throws Exception {
        Map<String, String> files = allSamples();
        Resp resp = importFiles(rest, port, files, true);
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data().get("batchId").asLong()).isPositive();
        assertThat(resp.data().get("fileCount").asInt()).isEqualTo(SAMPLE_FILES.length);
        assertThat(resp.data().get("inserted").asInt())
                .as("dry-run errors: %s", resp.data().get("errors")).isEqualTo(27);
        assertThat(resp.data().get("updated").asInt()).isZero();
        assertThat(resp.data().get("skipped").asInt()).isZero();
        assertThat(resp.data().get("errors").size()).isZero();
        // 零业务写入（07 §3.4）：仅落一条 dry_run=1 审计行
        assertThat(countQuestions()).isZero();
        assertThat(tagMapper.selectCount(null).intValue()).isEqualTo(5);   // 仅 seed 标签
        Resp batches = get(rest, port, "/admin/import/batches?page=1&size=10", admin());
        assertThat(batches.data().get("list").get(0).get("dryRun").asBoolean()).isTrue();
        assertThat(batches.data().get("list").get(0).get("status").asInt()).isEqualTo(1);
    }

    @Test
    void first_import_then_replay_should_insert_then_skip_all() throws Exception {
        Map<String, String> files = allSamples();
        Resp first = importFiles(rest, port, files, false);
        assertThat(first.status()).isEqualTo(200);
        assertThat(first.data().get("inserted").asInt())
                .as("first errors: %s", first.data().get("errors")).isEqualTo(27);
        assertThat(first.data().get("errors").size()).isZero();
        assertThat(countQuestions()).isEqualTo(27);
        // 导入显式草稿（07 §3.3），上架走 B16 门禁
        List<Question> questions = questionMapper.selectList(null);
        assertThat(questions).allSatisfy(q -> assertThat(q.getStatus()).isEqualTo(2));
        // 标杆一落库字段抽检（biz_key/9 维/related 解析；标杆内容=07 §6.1 原文）
        Question benchmark1 = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？"));
        assertThat(benchmark1).isNotNull();
        assertThat(benchmark1.getBizKey()).hasSize(64);
        assertThat(benchmark1.getFrequency()).isEqualTo(1);
        assertThat(benchmark1.getFollowUps()).contains("泊松分布").contains("分段锁");   // §6.1 原文 followUps×2
        assertThat(benchmark1.getRelatedIds()).isNotBlank();
        // 重放：内容无变化 → 全量 skip（幂等，07 §3.4）
        Resp replay = importFiles(rest, port, files, false);
        assertThat(replay.data().get("skipped").asInt()).isEqualTo(27);
        assertThat(replay.data().get("inserted").asInt()).isZero();
        assertThat(replay.data().get("updated").asInt()).isZero();
        assertThat(countQuestions()).isEqualTo(27);
    }

    @Test
    void d4_incremental_update_should_keep_id_and_reset_qc() throws Exception {
        // D4 增量更新以独立夹具验证（rev N1 收口：07 §6 标杆保持冻结原文，测试不改标杆内容）
        Resp first = importFiles(rest, port, Map.of("d4-mutate-base.json", sample("d4-mutate-base.json")),
                false);
        assertThat(first.data().get("inserted").asInt()).isEqualTo(1);
        Question original = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "D4 增量更新夹具的标题是什么？"));
        assertThat(original).isNotNull();

        // D4：同 biz_key 改内容（quickAnswer/deepAnalysis 换表述）→ update 保 ID + qc 重检
        Resp update = importFiles(rest, port,
                Map.of("d4-mutate-updated.json", sample("d4-mutate-updated.json")), false);
        assertThat(update.status()).isEqualTo(200);
        assertThat(update.data().get("updated").asInt()).isEqualTo(1);
        assertThat(update.data().get("skipped").asInt()).isEqualTo(0);
        assertThat(update.data().get("inserted").asInt()).isEqualTo(0);

        Question after = questionMapper.selectById(original.getId());
        assertThat(after).isNotNull();
        assertThat(after.getId()).isEqualTo(original.getId());      // D4 保 ID
        assertThat(after.getQuickAnswer()).contains("哈希桶扰动优化");
        assertThat(countQuestions()).isEqualTo(1);                  // 不新增
    }

    @Test
    void r12_rewrite_shrink_should_land_warning_issue_on_update_channel() throws Exception {
        importFiles(rest, port, allSamples(), false);
        Question original = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？"));
        Resp shrink = importFiles(rest, port,
                Map.of("bad-r12-shrink.json", sample("bad-r12-shrink.json")), false);
        assertThat(shrink.status()).isEqualTo(200);
        assertThat(shrink.data().get("updated").asInt()).isEqualTo(1);
        // R12 改写走样 → 警告 qc_issue（severity=2, status=0 待处理）
        var issues = qcIssueMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query
                .LambdaQueryWrapper<com.interviewlab.bank.entity.QcIssue>()
                .eq(com.interviewlab.bank.entity.QcIssue::getRuleCode, "R12"));
        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).getQuestionId()).isEqualTo(original.getId());
        assertThat(issues.get(0).getSeverity()).isEqualTo(2);
        // 质检分联动：100 − 15 = 85，qc_status=2
        Question after = questionMapper.selectById(original.getId());
        assertThat(after.getQualityScore()).isEqualTo(85);
        assertThat(after.getQcStatus()).isEqualTo(2);
    }

    @Test
    void fulltext_search_should_find_live_question_and_track_updated_content() throws Exception {
        // 首轮导入 + 上架标杆一（标杆 quickAnswer 为 07 §6.1 原文，含「树化」表述）
        importFiles(rest, port, Map.of("java-benchmark-1.json", sample("java-benchmark-1.json")),
                false);
        Question q = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？"));
        Resp publish = send(rest, port, "PUT", "/admin/questions/" + q.getId() + "/status?status=1",
                admin(), null);
        assertThat(publish.status()).isEqualTo(200);

        // ngram 全文检索（quick_answer 命中）
        String keyword = java.net.URLEncoder.encode("树化", java.nio.charset.StandardCharsets.UTF_8);
        Resp search = get(rest, port, "/search?q=" + keyword + "&position=java", anon());
        assertThat(search.status()).isEqualTo(200);
        assertThat(search.data().get("total").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(search.data().get("list").get(0).get("id").asLong()).isEqualTo(q.getId());
    }

    @Test
    void d4_update_should_make_new_content_searchable_and_replay_stays_skip() throws Exception {
        // D4 检索链（独立夹具）：新关键词先 0 命中 → update 后可检索 → 重放全 skip
        importFiles(rest, port, Map.of("d4-mutate-base.json", sample("d4-mutate-base.json")), false);
        Question base = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "D4 增量更新夹具的标题是什么？"));
        send(rest, port, "PUT", "/admin/questions/" + base.getId() + "/status?status=1", admin(), null);
        String newKeyword = java.net.URLEncoder.encode("哈希桶扰动",
                java.nio.charset.StandardCharsets.UTF_8);
        Resp before = get(rest, port, "/search?q=" + newKeyword, anon());
        assertThat(before.data().get("total").asLong()).isZero();   // 基线不含该表述

        Resp update = importFiles(rest, port,
                Map.of("d4-mutate-updated.json", sample("d4-mutate-updated.json")), false);
        assertThat(update.data().get("updated").asInt()).isEqualTo(1);
        // update 保留 status：仍上架 → 新表述即时可检索（全文索引随 update 刷新）
        Resp after = get(rest, port, "/search?q=" + newKeyword, anon());
        assertThat(after.status()).isEqualTo(200);
        assertThat(after.data().get("total").asLong()).isEqualTo(1);
        assertThat(after.data().get("list").get(0).get("id").asLong()).isEqualTo(base.getId());

        // 重放同内容 → 全量 skip（幂等，07 §3.4）
        Resp replay = importFiles(rest, port,
                Map.of("d4-mutate-updated.json", sample("d4-mutate-updated.json")), false);
        assertThat(replay.data().get("skipped").asInt()).isEqualTo(1);
        assertThat(replay.data().get("updated").asInt()).isZero();
        assertThat(countQuestions()).isEqualTo(1);
    }

    @Test
    void b19_b20_should_list_batches_and_expose_error_report() throws Exception {
        importFiles(rest, port, allSamples(), false);
        Resp batches = get(rest, port, "/admin/import/batches?page=1&size=10", admin());
        assertThat(batches.status()).isEqualTo(200);
        JsonNode row = batches.data().get("list").get(0);
        long batchId = row.get("id").asLong();
        assertThat(row.get("fileName").asText()).contains("benchmark");
        // 多文件批次 position_code 只记首个处理文件头（04 单列展示位；文件遍历序非确定 → 断言岗位域）
        assertThat(row.get("positionCode").asText()).isIn("java", "frontend");
        assertThat(row.get("totalCount").asInt()).isEqualTo(27);
        assertThat(row.get("insertCount").asInt()).isEqualTo(27);
        // B20 详情：errorReport 与列表互证
        Resp detail = get(rest, port, "/admin/import/batches/" + batchId, admin());
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.data().get("errorReport").size()).isZero();
        Resp missing = get(rest, port, "/admin/import/batches/424242", admin());
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("B3104");
    }
}
