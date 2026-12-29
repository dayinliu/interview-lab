package com.interviewlab.bank.it;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.bank.BankServiceApplication;
import com.interviewlab.bank.entity.QcIssue;
import com.interviewlab.bank.entity.Question;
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
 * T3 机检规则全链路（07 §5 规则正反例的入库级验证，任务测试用例 T3 的 IT 部分）：
 * 阻断条目 errors[] 码值与 [Rxx] 前缀、警告条目 qc_issue 落库与严重度、
 * B21/B22 质检工作台、B16 上架门禁、B17 删除保护、internal B31~B34。
 * （规则本体的逐条正/反例在 L1 QcRuleEngineTest，两层互补。）
 */
@SpringBootTest(classes = BankServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-bank-tables.sql", "/sql/seed-bank-taxonomy.sql"})
class BankQcRulesIT extends BankITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private com.interviewlab.bank.mapper.QuestionMapper questionMapper;

    @Autowired
    private com.interviewlab.bank.mapper.QcIssueMapper qcIssueMapper;

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
    }

    private int countQuestions() {
        return questionMapper.selectCount(null).intValue();
    }

    private String flatErrors(Resp resp) {
        StringBuilder sb = new StringBuilder();
        JsonNode errors = resp.data().get("errors");
        if (errors != null) {
            for (JsonNode e : errors) {
                sb.append(e.get("line").asInt()).append(':').append(e.get("code").asText())
                        .append(':').append(e.get("message").asText()).append('\n');
            }
        }
        return sb.toString();
    }

    /** 一次性投喂坏样本矩阵，errors[] 与预期逐条对齐（line=questions 1-based 序号）。 */
    private Resp feedBlockingRules() throws Exception {
        Map<String, String> files = new HashMap<>();
        files.put("bad-r01-url.json", sample("bad-r01-url.json"));
        files.put("bad-r02-secret.json", sample("bad-r02-secret.json"));
        files.put("bad-r03-title.json", sample("bad-r03-title.json"));
        files.put("bad-r04-length.json", sample("bad-r04-length.json"));
        files.put("bad-r04-unknown-key.json", sample("bad-r04-unknown-key.json"));
        files.put("bad-r08-fence.json", sample("bad-r08-fence.json"));
        files.put("bad-r10-knowledge.json", sample("bad-r10-knowledge.json"));
        files.put("bad-r10-category.json", sample("bad-r10-category.json"));
        files.put("bad-r11-tag.json", sample("bad-r11-tag.json"));
        files.put("bad-r07-block.json", sample("bad-r07-block.json"));
        files.put("bad-f2-schemaVersion.json", sample("bad-f2-schemaVersion.json"));
        files.put("bad-f4-header.json", sample("bad-f4-header.json"));
        files.put("bad-batch-dup.json", sample("bad-batch-dup.json"));
        Resp resp = importFiles(rest, port, files, false);
        assertThat(resp.status()).isEqualTo(200);
        return resp;
    }

    @Test
    void blocking_rules_should_report_error_lines_with_registered_codes() throws Exception {
        Resp resp = feedBlockingRules();
        String log = flatErrors(resp);
        // 阻断语义：B1103 带 [Rxx] 前缀；结构类 B1101/B3102；批内重复 B4101；文件级 line=0
        assertThat(log).contains("1:B1103:[R01]");
        assertThat(log).contains("1:B1103:[R02]");
        assertThat(log).contains("1:B1103:[R03] stem 缺省");
        assertThat(log).contains("1:B1103:[R04] quickAnswer");
        assertThat(log).contains("1:B1103:[R04] 未声明字段").contains("source");
        assertThat(log).contains("1:B1103:[R08]");
        assertThat(log).contains("1:B3102:[R10]").contains("not-exist-slug");
        assertThat(log).contains("1:B1101:[R10]").contains("no-such-category");
        assertThat(log).contains("1:B3102:[R11]");
        assertThat(log).contains("1:B1103:[R03] 正文命中版本动作断言");
        assertThat(log).contains("2:B4101:");            // 批内重复先到先得
        assertThat(log).contains("1:B1101:条目 position/categorySlug 与文件头不一致");            // F4 头不一致（单条目文件 line=1）
        assertThat(log).contains("0:B1103:bad-f2-schemaVersion.json 文件包结构不合规");            // F2 schemaVersion line=0
        // 零阻断条目入库：batch-dup 首条（先到先得）
        assertThat(resp.data().get("inserted").asInt()).isEqualTo(1);
        assertThat(countQuestions()).isEqualTo(1);
    }

    @Test
    void file_level_prechecks_should_reject_whole_file_and_stay_out_of_total() throws Exception {
        Map<String, String> files = new HashMap<>();
        files.put("bad-f2-schemaVersion.json", sample("bad-f2-schemaVersion.json"));
        files.put("bad-f3-overflow.json", sample("bad-f3-overflow.json"));
        files.put("bad-f1-broken.json", sample("bad-f1-broken.json"));
        Resp resp = importFiles(rest, port, files, false);
        assertThat(resp.status()).isEqualTo(200);
        JsonNode errors = resp.data().get("errors");
        assertThat(errors.size()).isEqualTo(3);   // errors[] 仍逐文件记录（line=0）
        assertThat(errors.get(0).get("line").asInt()).isZero();
        assertThat(errors.get(0).get("code").asText()).isEqualTo("B1103");   // F2
        assertThat(errors.get(1).get("line").asInt()).isZero();
        assertThat(errors.get(1).get("code").asText()).isEqualTo("B1103");   // F3
        assertThat(errors.get(2).get("code").asText()).isEqualTo("G0102");   // F1
        assertThat(countQuestions()).isZero();
        // 07 §3.4：文件级拒绝不计入题目 total_count / errorCount（B19 批次行互证）
        Resp batches = get(rest, port, "/admin/import/batches?page=1&size=10", admin());
        JsonNode row = batches.data().get("list").get(0);
        assertThat(row.get("totalCount").asInt()).isZero();
        assertThat(row.get("errorCount").asInt()).isZero();
        assertThat(row.get("status").asInt()).isEqualTo(1);
    }

    @Test
    void warning_rules_should_land_qc_issues_with_severity_two() throws Exception {
        // R09 前置：先导入标杆一作为近似重复基准
        importFiles(rest, port, Map.of("java-benchmark-1.json", sample("java-benchmark-1.json")),
                false);
        Map<String, String> warnings = new HashMap<>();
        warnings.put("bad-r05-freq.json", sample("bad-r05-freq.json"));
        warnings.put("bad-r07-warn.json", sample("bad-r07-warn.json"));
        warnings.put("bad-r09-similar.json", sample("bad-r09-similar.json"));
        warnings.put("bad-r14-markdown.json", sample("bad-r14-markdown.json"));
        Resp resp = importFiles(rest, port, warnings, false);
        assertThat(resp.status()).isEqualTo(200);
        // 失败时展平错误明细，便于定位（正常应为空）
        org.assertj.core.api.Assertions.assertThat(flatErrors(resp))
                .as("警告样本应全部入库").isEmpty();
        assertThat(resp.data().get("inserted").asInt()).isEqualTo(4);

        // R05：入库降级 frequency 2 + qc_issue
        Question downgraded = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "测试 R05 降级的标题是什么？"));
        assertThat(downgraded.getFrequency()).isEqualTo(2);
        // R14：入库 + 待处理问题
        Question r14 = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "测试 R14 命中的标题是什么？"));
        assertThat(r14).isNotNull();

        List<QcIssue> pending = qcIssueMapper.selectList(new LambdaQueryWrapper<QcIssue>()
                .eq(QcIssue::getStatus, 0));
        Map<String, Long> byRule = pending.stream().collect(java.util.stream.Collectors
                .groupingBy(QcIssue::getRuleCode, java.util.stream.Collectors.counting()));
        assertThat(byRule).containsKeys("R05", "R07", "R09", "R14");
        assertThat(pending).allSatisfy(issue -> assertThat(issue.getSeverity()).isEqualTo(2));
        // 质检分与状态联动：有未处理 issue → qc_status=2、score=85
        Question downgradedAfter = questionMapper.selectById(downgraded.getId());
        assertThat(downgradedAfter.getQcStatus()).isEqualTo(2);
        assertThat(downgradedAfter.getQualityScore()).isEqualTo(85);
    }

    @Test
    void b21_b22_should_list_and_handle_issues_with_score_recompute() throws Exception {
        importFiles(rest, port, Map.of("bad-r05-freq.json", sample("bad-r05-freq.json")), false);
        Question q = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "测试 R05 降级的标题是什么？"));

        // B21 分页与过滤
        Resp issues = get(rest, port, "/admin/qc/issues?page=1&size=10&severity=2&status=0", admin());
        assertThat(issues.status()).isEqualTo(200);
        assertThat(issues.data().get("total").asLong()).isGreaterThanOrEqualTo(1);
        JsonNode row = issues.data().get("list").get(0);
        long issueId = row.get("id").asLong();
        assertThat(row.get("ruleCode").asText()).isEqualTo("R05");
        assertThat(row.get("severity").asInt()).isEqualTo(2);

        // B22 非法处理值 → G0101；不存在 → B3104
        Resp illegal = send(rest, port, "PUT", "/admin/qc/issues/" + issueId, admin(),
                Map.of("status", 0));
        assertThat(illegal.status()).isEqualTo(400);
        assertThat(illegal.codeText()).isEqualTo("G0101");
        Resp missing = send(rest, port, "PUT", "/admin/qc/issues/424242", admin(),
                Map.of("status", 1));
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("B3104");

        // B22 已修复 → 质检分重算 100、qc_status=1
        Resp handle = send(rest, port, "PUT", "/admin/qc/issues/" + issueId, admin(),
                Map.of("status", 1));
        assertThat(handle.status()).isEqualTo(200);
        Question after = questionMapper.selectById(q.getId());
        assertThat(after.getQualityScore()).isEqualTo(100);
        assertThat(after.getQcStatus()).isEqualTo(1);
    }

    @Test
    void b16_publish_gate_and_b17_delete_protection_should_hold() throws Exception {
        importFiles(rest, port, Map.of("bad-r14-markdown.json", sample("bad-r14-markdown.json")),
                false);
        Question r14 = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "测试 R14 命中的标题是什么？"));

        // 上架门禁（2→1）：存在未处理 issue（qc_status=2）→ B1103
        Resp blocked = send(rest, port, "PUT",
                "/admin/questions/" + r14.getId() + "/status?status=1", admin(), null);
        assertThat(blocked.status()).isEqualTo(400);
        assertThat(blocked.codeText()).isEqualTo("B1103");

        // rev S2 绕过封堵：先降到下架态（0），0→1 同样被门禁拦截
        assertThat(send(rest, port, "PUT", "/admin/questions/" + r14.getId() + "/status?status=0",
                admin(), null).status()).isEqualTo(200);
        Resp blockedFromOffline = send(rest, port, "PUT",
                "/admin/questions/" + r14.getId() + "/status?status=1", admin(), null);
        assertThat(blockedFromOffline.status()).isEqualTo(400);
        assertThat(blockedFromOffline.codeText()).isEqualTo("B1103");   // 0→1 门禁

        // 处理全部 issue 后过门禁（0→1）
        List<QcIssue> pending = qcIssueMapper.selectList(new LambdaQueryWrapper<QcIssue>()
                .eq(QcIssue::getQuestionId, r14.getId()).eq(QcIssue::getStatus, 0));
        for (QcIssue issue : pending) {
            assertThat(send(rest, port, "PUT", "/admin/qc/issues/" + issue.getId(), admin(),
                    Map.of("status", 2)).status()).isEqualTo(200);
        }
        Resp published = send(rest, port, "PUT",
                "/admin/questions/" + r14.getId() + "/status?status=1", admin(), null);
        assertThat(published.status()).isEqualTo(200);

        // B17：上架中禁删 → 409 B4104；下架后可删
        Resp deleteOnline = delete(rest, port, "/admin/questions/" + r14.getId(), admin());
        assertThat(deleteOnline.status()).isEqualTo(409);
        assertThat(deleteOnline.codeText()).isEqualTo("B4104");
        assertThat(send(rest, port, "PUT",
                "/admin/questions/" + r14.getId() + "/status?status=0", admin(), null)
                .status()).isEqualTo(200);
        assertThat(delete(rest, port, "/admin/questions/" + r14.getId(), admin())
                .status()).isEqualTo(200);
        assertThat(questionMapper.selectById(r14.getId())).isNull();
    }

    @Test
    void b17_delete_should_remove_route_and_collection_items_and_keep_counts_consistent()
            throws Exception {
        // rev F1/S3：删除题目须同步清理 route_stage_item/collection_item，
        // 且 B8/B10 列表计数与 B9/B11 详情渲染条目数一致
        importFiles(rest, port,
                Map.of("java-concurrent-extra.json", sample("java-concurrent-extra.json")), false);
        List<Question> imported = questionMapper.selectList(null);
        assertThat(imported).hasSize(3);
        long victimId = imported.get(0).getId();   // 草稿题可删

        Resp route = send(rest, port, "POST", "/admin/routes", admin(),
                Map.of("positionId", 1, "name", "删除联动路线", "slug", "delete-link-route"));
        long routeId = route.data().get("id").asLong();
        long stageId = send(rest, port, "POST", "/admin/routes/" + routeId + "/stages", admin(),
                Map.of("name", "阶段", "goal", "g")).data().get("id").asLong();
        Resp collection = send(rest, port, "POST", "/admin/collections", admin(),
                Map.of("positionId", 1, "name", "删除联动题单", "slug", "delete-link-collection"));
        long collectionId = collection.data().get("id").asLong();
        send(rest, port, "POST", "/admin/routes/stages/" + stageId + "/items", admin(),
                Map.of("questionIds", List.of(victimId)));
        send(rest, port, "POST", "/admin/collections/" + collectionId + "/items", admin(),
                Map.of("questionIds", List.of(victimId)));
        // 上架 victim → 渲染可见（1 条）；列表计数 1
        send(rest, port, "PUT", "/admin/questions/" + victimId + "/status?status=1", admin(), null);
        Resp routesBefore = get(rest, port, "/routes?position=java", anon());
        long listCountBefore = 0;
        for (JsonNode r : routesBefore.data()) {
            if (r.get("id").asLong() == routeId) {
                listCountBefore = r.get("questionCount").asLong();
            }
        }
        assertThat(listCountBefore).isEqualTo(1);

        String directory = "/internal/bank/routes/batch?ids=" + routeId + ",999999";
        JsonNode snapshots = get(rest, port, directory, anon()).data();
        assertThat(snapshots.size()).isEqualTo(1);
        assertThat(snapshots.at("/0/id").asLong()).isEqualTo(routeId);
        assertThat(snapshots.at("/0/stages/0/id").asLong()).isEqualTo(stageId);
        assertThat(snapshots.at("/0/stages/0/questionIds/0").asLong()).isEqualTo(victimId);
        JsonNode positions = get(rest, port, "/internal/bank/positions", anon()).data();
        assertThat(positions.at("/0/code").asText()).isEqualTo("java");
        String briefs = "/internal/bank/questions/briefs?position=java&page=1&size=10";
        JsonNode page = get(rest, port, briefs, anon()).data();
        assertThat(page.get("total").asLong()).isEqualTo(1);
        assertThat(page.at("/list/0/id").asLong()).isEqualTo(victimId);
        assertThat(page.at("/list/0").has("quickAnswer")).isFalse();

        // 下架 → 删除：关联条目随删
        send(rest, port, "PUT", "/admin/questions/" + victimId + "/status?status=0", admin(), null);
        assertThat(delete(rest, port, "/admin/questions/" + victimId, admin()).status()).isEqualTo(200);
        var jdbc = jdbcTemplate();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM route_stage_item WHERE question_id = ?", Integer.class,
                victimId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM collection_item WHERE question_id = ?", Integer.class,
                victimId)).isZero();
        assertThat(questionMapper.selectById(victimId)).isNull();

        // 计数一致：B8 列表 questionCount == B9 详情 items 合计（0==0）
        Resp routesAfter = get(rest, port, "/routes?position=java", anon());
        long listCountAfter = -1;
        for (JsonNode r : routesAfter.data()) {
            if (r.get("id").asLong() == routeId) {
                listCountAfter = r.get("questionCount").asLong();
            }
        }
        assertThat(listCountAfter).isZero();
        assertThat(get(rest, port, directory, anon()).data().at("/0/stages/0/questionIds").isEmpty()).isTrue();
        assertThat(get(rest, port, briefs, anon()).data().get("total").asLong()).isZero();
        Resp routeDetail = get(rest, port, "/routes/delete-link-route", anon());
        long detailCount = routeDetail.data().get("stages").get(0).get("items").size();
        assertThat(routeDetail.data().get("route").get("questionCount").asLong())
                .isEqualTo(listCountAfter).isEqualTo(detailCount);
        // B10/B11 同构互证
        Resp collections = get(rest, port, "/collections?position=java", anon());
        long colListCount = -1;
        for (JsonNode c : collections.data()) {
            if (c.get("id").asLong() == collectionId) {
                colListCount = c.get("questionCount").asLong();
            }
        }
        Resp colDetail = get(rest, port, "/collections/delete-link-collection", anon());
        assertThat(colListCount).isZero();
        assertThat(colDetail.data().get("items").size()).isZero();
        assertThat(colDetail.data().get("collection").get("questionCount").asLong()).isZero();
    }

    @Test
    void r13_batch_level_distribution_should_land_question_null_issue() throws Exception {
        // R13 批次级：3/3 高频（100% > 40%）→ qc_issue(question_id=NULL, batch_id 非空, severity=2)
        Resp resp = importFiles(rest, port, Map.of("r13-skew.json", sample("r13-skew.json")), false);
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data().get("inserted").asInt()).isEqualTo(3);
        List<QcIssue> batchIssues = qcIssueMapper.selectList(new LambdaQueryWrapper<QcIssue>()
                .isNull(QcIssue::getQuestionId));
        assertThat(batchIssues).hasSize(1);
        assertThat(batchIssues.get(0).getBatchId()).isNotNull();
        assertThat(batchIssues.get(0).getRuleCode()).isEqualTo("R13");
        assertThat(batchIssues.get(0).getSeverity()).isEqualTo(2);
        assertThat(batchIssues.get(0).getDetail()).contains("高频");
    }

    @Test
    void internal_b31_to_b34_should_serve_snapshots_and_stats() throws Exception {
        importFiles(rest, port, Map.of("java-benchmark-1.json", sample("java-benchmark-1.json")),
                false);
        Question q = questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getTitle, "HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？"));

        // B31 快照批量（缺失 id 跳过；任意状态返回，快照消费方自行校验——此处草稿可见）
        Resp batch = get(rest, port, "/internal/bank/questions/batch?ids=" + q.getId() + ",99999",
                anon());
        assertThat(batch.status()).isEqualTo(200);
        assertThat(batch.data().size()).isEqualTo(1);
        assertThat(batch.data().get(0).get("title").asText()).contains("HashMap");
        assertThat(batch.data().get(0).get("categoryName").asText()).isEqualTo("集合框架");

        // 上架后 B32 才有抽样命中（B32 仅取上架题）
        assertThat(send(rest, port, "PUT", "/admin/questions/" + q.getId() + "/status?status=1",
                admin(), null).status()).isEqualTo(200);

        // B32 抽样（count 边界 G0101；不足 → 顶层 short=true 显式标志，data 仍为数组）
        Resp sample = get(rest, port,
                "/internal/bank/questions/sample?position=java&count=1", anon());
        assertThat(sample.status()).isEqualTo(200);
        assertThat(sample.data().size()).isEqualTo(1);
        assertThat(sample.body().get("short").isBoolean()).isTrue();     // 响应顶层恒输出
        assertThat(sample.body().get("short").asBoolean()).isFalse();    // 命中 1 == 请求 1 → 足量
        Resp insufficient = get(rest, port,
                "/internal/bank/questions/sample?position=java&count=5", anon());
        assertThat(insufficient.status()).isEqualTo(200);
        assertThat(insufficient.data().size()).isEqualTo(1);
        assertThat(insufficient.body().get("short").asBoolean()).isTrue();   // 不足返回全部 + short=true
        Resp emptySample = get(rest, port,
                "/internal/bank/questions/sample?position=ops&count=3", anon());
        assertThat(emptySample.status()).isEqualTo(200);
        assertThat(emptySample.data().size()).isZero();                  // 空结果：data=[] 且 short=true
        assertThat(emptySample.body().get("short").isBoolean()).isTrue();
        assertThat(emptySample.body().get("short").asBoolean()).isTrue();
        Resp badSample = get(rest, port,
                "/internal/bank/questions/sample?position=java&count=0", anon());
        assertThat(badSample.status()).isEqualTo(400);
        assertThat(badSample.codeText()).isEqualTo("G0101");

        // B33 统计汇总（标杆已上架：上架计数位为 1，草稿位 0；pendingQc=R13 批次级待处理 1）
        Resp summary = get(rest, port, "/internal/bank/stats/summary", anon());
        assertThat(summary.status()).isEqualTo(200);
        assertThat(summary.data().get("questionTotal").asLong()).isEqualTo(1);
        assertThat(summary.data().get("byPosition").get("java").asLong()).isEqualTo(1);
        assertThat(summary.data().get("byPosition").get("ops").asLong()).isZero();   // 预留岗位出键补零
        assertThat(summary.data().get("draftCount").asLong()).isZero();
        assertThat(summary.data().get("pendingQc").asLong()).isEqualTo(1);

        // B34 趋势：days 越界 G0101；合法返回零填充序列
        Resp trend = get(rest, port, "/internal/bank/stats/trend?days=3", anon());
        assertThat(trend.status()).isEqualTo(200);
        assertThat(trend.data().size()).isEqualTo(3);
        assertThat(trend.data().get(2).get("newQuestions").asLong()).isEqualTo(1);   // 今日导入
        Resp badTrend = get(rest, port, "/internal/bank/stats/trend?days=91", anon());
        assertThat(badTrend.status()).isEqualTo(400);
        assertThat(badTrend.codeText()).isEqualTo("G0101");
    }

    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate() {
        return context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
    }

    @Autowired
    private org.springframework.context.ApplicationContext context;
}
