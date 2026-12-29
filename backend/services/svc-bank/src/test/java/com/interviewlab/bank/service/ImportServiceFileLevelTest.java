package com.interviewlab.bank.service;

import com.interviewlab.bank.config.BankServiceProperties;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.ImportBatch;
import com.interviewlab.bank.entity.KnowledgeNode;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.mapper.ImportBatchMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.service.qc.QcRuleEngine;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 导入管线单测（文件级前置 F1~F5、条目绑定未声明字段、F4 头一致性、批内重复 B4101、
 * skip 短路零写入、dry-run 零业务写入仅落审计行；07 §3.4 冻结语义，06 §2 必测项
 * 「导入 upsert 三态判定」的 L1 部分——D4 增量更新保 ID 由 L2 IT 覆盖真实库）。
 */
class ImportServiceFileLevelTest {

    private ImportBatchMapper importBatchMapper;
    private QuestionMapper questionMapper;
    private TaxonomyService taxonomyService;
    private QuestionContentService questionContentService;
    private QcIssueService qcIssueService;
    private ImportBatchLock importBatchLock;
    private ImportService service;

    private static final UserPrincipal ADMIN = new UserPrincipal(9L, "admin", "ADMIN");

    private static final String DEEP = "深度解析占位文本用于满足三百字最低长度门槛的测试要求。".repeat(20);

    /** L1 无 DB 事务管理器：no-op 实现（事务语义归 L2 IT 验证）。 */
    private static final PlatformTransactionManager NOOP_TX = new PlatformTransactionManager() {
        @Override
        public org.springframework.transaction.TransactionStatus getTransaction(
                org.springframework.transaction.TransactionDefinition definition) {
            return new org.springframework.transaction.support.SimpleTransactionStatus();
        }

        @Override
        public void commit(org.springframework.transaction.TransactionStatus status) {
        }

        @Override
        public void rollback(org.springframework.transaction.TransactionStatus status) {
        }
    };

    @BeforeEach
    void setUp() {
        importBatchMapper = mock(ImportBatchMapper.class);
        questionMapper = mock(QuestionMapper.class);
        taxonomyService = mock(TaxonomyService.class);
        questionContentService = mock(QuestionContentService.class);
        qcIssueService = mock(QcIssueService.class);
        importBatchLock = mock(ImportBatchLock.class);
        when(importBatchLock.acquire()).thenReturn("lock-token");
        when(importBatchLock.renew("lock-token")).thenReturn(true);
        BankServiceProperties properties = new BankServiceProperties();
        service = new ImportService(importBatchMapper, questionMapper, new QuestionKeys(),
                taxonomyService, questionContentService, qcIssueService,
                QcRuleEngine.withDefaults(), properties, importBatchLock, txProvider());
        // 模拟 DB 自增回填：真实插入路径 entity.id 非空（后续 tag/issue 关联依赖）
        when(questionMapper.insert(any(Question.class))).thenAnswer(inv -> {
            inv.getArgument(0, Question.class).setId(1L);
            return 1;
        });
    }

    private void stubTaxonomy() {
        Position java = new Position();
        java.setId(1L);
        java.setCode("java");
        java.setQuestionTarget(500);
        when(taxonomyService.resolvePosition("java")).thenReturn(java);
        Category collections = new Category();
        collections.setId(11L);
        collections.setSlug("collections");
        collections.setQuestionTarget(45);
        when(taxonomyService.resolveCategory(1L, "collections")).thenReturn(collections);
        KnowledgeNode hashmap = new KnowledgeNode();
        hashmap.setId(102L);
        hashmap.setSlug("hashmap");
        when(taxonomyService.resolveKnowledge(1L, "hashmap")).thenReturn(hashmap);
        when(taxonomyService.knowledgeNodesOfPosition(1L)).thenReturn(List.of(hashmap));
    }

    private static String filePackage(String category, String... questionJsons) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"schemaVersion\":\"2.0\",\"position\":\"java\",\"categorySlug\":\"")
                .append(category).append("\",\"questions\":[");
        for (int i = 0; i < questionJsons.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(questionJsons[i]);
        }
        return sb.append("]}").toString();
    }

    private static String validQuestion(String title) {
        return "{\"position\":\"java\",\"categorySlug\":\"collections\",\"knowledgeSlug\":\"hashmap\","
                + "\"title\":\"" + title + "\","
                + "\"quickAnswer\":\"这是一条三十字以上的面试速答，用于通过最小长度校验的门槛要求。\","
                + "\"deepAnalysis\":\"" + DEEP + "\","
                + "\"codeExample\":\"```java\\nint a = 1;\\n```\","
                + "\"followUps\":[{\"question\":\"追问怎么落地？\",\"hint\":\"给步骤\"}],"
                + "\"difficulty\":2,\"frequency\":2}";
    }

    private static MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("files[]", name, "application/json",
                content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void f1_should_reject_broken_json_with_g0102_and_exclude_from_total() {
        stubTaxonomy();
        var result = service.importFiles(List.of(file("broken.json", "{\"a\": ")), false, ADMIN);
        assertThat(result.inserted()).isZero();
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).line()).isZero();
        assertThat(result.errors().get(0).code()).isEqualTo("G0102");
        assertThat(result.errors().get(0).message()).contains("broken.json");
        // 批次行已落库（审计）；文件级拒绝仅记 errors[]，不参与题目 total（07 §3.4 F1 口径）
        ArgumentCaptor<ImportBatch> captor = ArgumentCaptor.forClass(ImportBatch.class);
        verify(importBatchMapper).updateById(captor.capture());
        assertThat(captor.getValue().getTotalCount()).isZero();
        assertThat(captor.getValue().getErrorCount()).isZero();
        assertThat(captor.getValue().getStatus()).isEqualTo(1);
    }

    @Test
    void mixed_f1_f4_and_valid_items_should_keep_file_level_out_of_total() {
        // 混合批次：F1 解析失败文件 + F4 头不一致条目 + 合法条目——
        // 文件级 F1 不计 total；条目级 F4 计 error；合法条目照常入库（错误隔离）
        stubTaxonomy();
        String mismatched = "{\"position\":\"java\",\"categorySlug\":\"concurrent\","
                + "\"title\":\"混合批次 F4 的标题是什么？\","
                + "\"quickAnswer\":\"这是一条三十字以上的面试速答，用于通过最小长度校验的门槛要求。\","
                + "\"deepAnalysis\":\"" + DEEP + "\","
                + "\"codeExample\":\"```java\\nint a = 1;\\n```\","
                + "\"followUps\":[{\"question\":\"问\"}],\"difficulty\":2,\"frequency\":2}";
        var result = service.importFiles(List.of(
                file("broken.json", "{\"a\": "),
                file("mix.json", filePackage("collections",
                        validQuestion("混合批次合法条目是什么？"), mismatched))), false, ADMIN);
        assertThat(result.errors()).hasSize(2);
        assertThat(result.errors().get(0).code()).isEqualTo("G0102");          // F1 文件级 line=0
        assertThat(result.errors().get(1).code()).isEqualTo("B1101");          // F4 条目级 line=2
        assertThat(result.errors().get(1).line()).isEqualTo(2);
        assertThat(result.inserted()).isEqualTo(1);
        // total = insert(1) + update(0) + skip(0) + error(1，仅条目级) = 2；F1 不参与
        ArgumentCaptor<ImportBatch> captor = ArgumentCaptor.forClass(ImportBatch.class);
        verify(importBatchMapper).updateById(captor.capture());
        assertThat(captor.getValue().getTotalCount()).isEqualTo(2);
        assertThat(captor.getValue().getErrorCount()).isEqualTo(1);
    }

    @Test
    void f2_should_reject_wrong_schema_version_with_b1103_at_line_zero() {
        stubTaxonomy();
        String bad = filePackage("collections", validQuestion("测试 F2 的标题是什么？"))
                .replace("\"schemaVersion\":\"2.0\"", "\"schemaVersion\":\"1.0\"");
        var result = service.importFiles(List.of(file("f2.json", bad)), false, ADMIN);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).code()).isEqualTo("B1103");
        assertThat(result.errors().get(0).line()).isZero();
        assertThat(result.inserted()).isZero();
    }

    @Test
    void f3_should_reject_over_limit_question_count() {
        stubTaxonomy();
        service = new ImportService(importBatchMapper, questionMapper, new QuestionKeys(),
                taxonomyService, questionContentService, qcIssueService,
                QcRuleEngine.withDefaults(), smallLimitProperties(2), importBatchLock, txProvider());
        String body = filePackage("collections", validQuestion("第一条 F3 是什么？"),
                validQuestion("第二条 F3 是什么？"), validQuestion("第三条 F3 是什么？"));
        var result = service.importFiles(List.of(file("f3.json", body)), false, ADMIN);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).code()).isEqualTo("B1103");
        assertThat(result.errors().get(0).message()).contains("上限 2");
    }

    @Test
    void f4_should_report_per_line_header_mismatch_with_b1101() {
        stubTaxonomy();
        String mismatched = "{\"position\":\"java\",\"categorySlug\":\"concurrent\","
                + "\"title\":\"F4 头不一致的标题是什么？\","
                + "\"quickAnswer\":\"这是一条三十字以上的面试速答，用于通过最小长度校验的门槛要求。\","
                + "\"deepAnalysis\":\"" + DEEP + "\","
                + "\"codeExample\":\"```java\\nint a = 1;\\n```\","
                + "\"followUps\":[{\"question\":\"问\"}],\"difficulty\":2,\"frequency\":2}";
        var result = service.importFiles(List.of(file("f4.json",
                filePackage("collections", validQuestion("正常条目是什么？"), mismatched))), false, ADMIN);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).line()).isEqualTo(2);
        assertThat(result.errors().get(0).code()).isEqualTo("B1101");
        assertThat(result.inserted()).isEqualTo(1);   // 错误隔离：正常条目照常入库
    }

    @Test
    void bind_should_reject_unknown_additional_properties_with_r04() {
        stubTaxonomy();
        String legacy = "{\"position\":\"java\",\"categorySlug\":\"collections\","
                + "\"title\":\"未声明字段的标题是什么？\","
                + "\"quickAnswer\":\"这是一条三十字以上的面试速答，用于通过最小长度校验的门槛要求。\","
                + "\"deepAnalysis\":\"" + DEEP + "\","
                + "\"followUps\":[{\"question\":\"问\"}],\"difficulty\":2,\"frequency\":2,"
                + "\"source\":\"1.0 遗留字段\"}";
        var result = service.importFiles(List.of(file("legacy.json",
                filePackage("collections", legacy))), false, ADMIN);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).code()).isEqualTo("B1103");
        assertThat(result.errors().get(0).message()).contains("[R04]").contains("source");
    }

    @Test
    void batch_duplicate_biz_key_should_report_b4101_and_keep_first() {
        stubTaxonomy();
        when(questionContentService.findByBizKey(any())).thenReturn(null);
        var result = service.importFiles(List.of(file("dup.json",
                filePackage("collections", validQuestion("批内重复的标题是什么？"),
                        validQuestion("批内重复的标题是什么？")))), false, ADMIN);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).code()).isEqualTo("B4101");
        assertThat(result.errors().get(0).line()).isEqualTo(2);
        assertThat(result.inserted()).isEqualTo(1);
    }

    @Test
    void r06_skip_should_happen_without_write_or_issue() {
        stubTaxonomy();
        // 既有题内容与入参完全一致 → skip 短路（先于机检，零写入零 issue）
        Question existing = new Question();
        existing.setId(5L);
        existing.setPositionId(1L);   // 知识点 slug 重建按岗位查询（null 会让 mock 落空）

        existing.setTitle("重放跳过的标题是什么？");
        existing.setQuickAnswer("这是一条三十字以上的面试速答，用于通过最小长度校验的门槛要求。");
        existing.setDeepAnalysis(DEEP);
        existing.setCodeExample("```java\nint a = 1;\n```");   // 与入参逐字段一致（9 维全量进 content_hash）
        existing.setFollowUps("[{\"question\":\"追问怎么落地？\",\"hint\":\"给步骤\"}]");
        existing.setDifficulty(2);
        existing.setFrequency(2);
        existing.setKnowledgeId(102L);           // knowledgeSlug 参与 content_hash：重建为同 slug
        existing.setRelatedIds("[]");
        when(questionContentService.findByBizKey(any())).thenReturn(existing);
        when(questionContentService.tagsOfQuestion(5L)).thenReturn(List.of());
        KnowledgeNode storedKnowledge = new KnowledgeNode();
        storedKnowledge.setId(102L);
        storedKnowledge.setSlug("hashmap");
        when(taxonomyService.knowledgeNodesOfPosition(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(storedKnowledge));
        var result = service.importFiles(List.of(file("replay.json",
                filePackage("collections", validQuestion("重放跳过的标题是什么？")))), false, ADMIN);
        assertThat(result.skipped()).isEqualTo(1);
        assertThat(result.inserted()).isZero();
        assertThat(result.updated()).isZero();
        verify(questionMapper, never()).insert(any(Question.class));
        verify(qcIssueService, never()).createWarnings(any(), any(), any());
    }

    @Test
    void dry_run_should_produce_counts_but_zero_business_write() {
        stubTaxonomy();
        var result = service.importFiles(List.of(file("dry.json",
                filePackage("collections", validQuestion("演练预检的标题是什么？")))), true, ADMIN);
        assertThat(result.inserted()).isEqualTo(1);       // 统计照常产出
        verify(questionMapper, never()).insert(any(Question.class));
        verify(qcIssueService, never()).createWarnings(any(), any(), any());
        verify(qcIssueService, never()).createBatchWarning(any(), any());
        ArgumentCaptor<ImportBatch> captor = ArgumentCaptor.forClass(ImportBatch.class);
        verify(importBatchMapper).updateById(captor.capture());
        assertThat(captor.getValue().getDryRun()).isEqualTo(1);   // 仅审计行
        assertThat(captor.getValue().getStatus()).isEqualTo(1);
    }

    @Test
    void release_failure_preserves_result_and_original_exception() {
        org.mockito.Mockito.doThrow(new IllegalStateException("redis down"))
                .when(importBatchLock).release("lock-token");
        var files = List.<org.springframework.web.multipart.MultipartFile>of(file("bad.json", "{"));
        assertThat(service.importFiles(files, false, ADMIN).errors().get(0).code()).isEqualTo("G0102");
        var original = new IllegalStateException("db down");
        when(importBatchMapper.selectCount(any())).thenThrow(original);
        assertThatThrownBy(() -> service.importFiles(files, false, ADMIN)).isSameAs(original);
    }

    @Test
    void should_throw_b4102_when_lock_not_acquired() {
        // 互斥主路径：第二请求 SETNX 失败 → 快速拒绝 409 B4102（07 §3.4）
        when(importBatchLock.acquire()).thenReturn(null);
        assertThatThrownBy(() -> service.importFiles(List.of(file("x.json",
                filePackage("collections", validQuestion("并发锁的标题是什么？")))), false, ADMIN))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B4102);
        verify(questionMapper, never()).insert(any(Question.class));
    }

    @Test
    void should_throw_b4102_when_processing_batch_leftover_exists() {
        // 兜底路径：Redis TTL 过期窗口内的崩溃残留 status=0 提交行（对后续事务可见）
        when(importBatchMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.importFiles(List.of(file("x.json",
                filePackage("collections", validQuestion("残留批次的标题是什么？")))), false, ADMIN))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B4102);
    }

    @Test
    void lock_should_release_even_when_import_fails() {
        // 失败后释放：导入中途抛错，finally 仍执行 release（覆盖回滚路径）
        stubTaxonomy();
        when(importBatchMapper.selectCount(any())).thenThrow(new IllegalStateException("db down"));
        assertThatThrownBy(() -> service.importFiles(List.of(file("x.json",
                filePackage("collections", validQuestion("锁释放的标题是什么？")))), false, ADMIN))
                .isInstanceOf(IllegalStateException.class);
        verify(importBatchLock).release("lock-token");
    }

    @Test
    void duplicate_key_on_upsert_should_report_b4101_per_item_and_keep_isolation() {
        // 批外并发撞 uk_biz_key：条目级 B4101 错误隔离（与 B14/B15 手工入口同码）
        stubTaxonomy();
        when(questionContentService.findByBizKey(any())).thenReturn(null);
        when(questionMapper.selectList(any())).thenReturn(java.util.List.of());   // R09 基线为空
        when(questionMapper.insert(any(Question.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_biz_key"));
        var result = service.importFiles(List.of(file("race.json",
                filePackage("collections", validQuestion("并发撞键的标题是什么？")))), false, ADMIN);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).code()).isEqualTo("B4101");
        assertThat(result.errors().get(0).line()).isEqualTo(1);
        assertThat(result.inserted()).isZero();
    }

    @Test
    void blocking_rule_should_isolate_error_and_continue_next_item() {
        stubTaxonomy();
        // 第 1 条命中 R01（URL），第 2 条合法 → 错误隔离逐条入库
        String bad = "{\"position\":\"java\",\"categorySlug\":\"collections\",\"title\":\"R01 的标题是什么？\","
                + "\"quickAnswer\":\"这是一条三十字以上的面试速答，用于通过最小长度校验的门槛要求。\","
                + "\"deepAnalysis\":\"参见 https://example.com/a 的说明。" + DEEP + "\","
                + "\"followUps\":[{\"question\":\"问\"}],\"difficulty\":2,\"frequency\":2}";
        var result = service.importFiles(List.of(file("mix.json",
                filePackage("collections", bad, validQuestion("隔离后合法条目是什么？")))), false, ADMIN);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0).code()).isEqualTo("B1103");
        assertThat(result.errors().get(0).message()).contains("[R01]");
        assertThat(result.inserted()).isEqualTo(1);
    }

    @Test
    void r05_downgrade_and_warning_should_land_on_update_channel_too() {
        stubTaxonomy();
        // 白名单不含 hashmap 的配置：R05 降级并警告
        BankServiceProperties noWhitelist = new BankServiceProperties();
        noWhitelist.getQc().setHighfreqWhitelist(java.util.Map.of("java", List.of("thread-pool")));
        service = new ImportService(importBatchMapper, questionMapper, new QuestionKeys(),
                taxonomyService, questionContentService, qcIssueService,
                QcRuleEngine.withDefaults(), noWhitelist, importBatchLock, txProvider());
        String highFreq = validQuestion("白名单外高频的标题是什么？")
                .replace("\"frequency\":2", "\"frequency\":1");
        when(questionContentService.findByBizKey(any())).thenReturn(null);
        var result = service.importFiles(List.of(file("r05.json",
                filePackage("collections", highFreq))), false, ADMIN);
        assertThat(result.inserted()).isEqualTo(1);
        assertThat(result.errors()).isEmpty();
        // 自动降级落库：applyContent 收到的有效频度为 2（questionContentService 为 mock，
        // 实体字段由该协作对象写入，降级断言落在协作参数上）
        verify(questionContentService).applyContent(any(), any(),
                org.mockito.ArgumentMatchers.eq(2), any(), any());
        org.mockito.Mockito.verify(qcIssueService).createWarnings(any(), any(),
                org.mockito.ArgumentMatchers.argThat(list -> !((List<?>) list).isEmpty()));
    }

    private static BankServiceProperties smallLimitProperties(int limit) {
        BankServiceProperties properties = new BankServiceProperties();
        properties.getImportCfg().setMaxQuestionsPerFile(limit);
        return properties;
    }

    /** ObjectProvider 桩：始终解析到 no-op 事务管理器。 */
    @SuppressWarnings("unchecked")
    private static org.springframework.beans.factory.ObjectProvider<PlatformTransactionManager> txProvider() {
        org.springframework.beans.factory.ObjectProvider<PlatformTransactionManager> provider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getObject()).thenReturn(NOOP_TX);
        return provider;
    }
}
