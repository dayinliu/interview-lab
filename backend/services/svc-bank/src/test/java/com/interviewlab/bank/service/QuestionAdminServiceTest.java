package com.interviewlab.bank.service;

import com.interviewlab.bank.config.BankServiceProperties;
import com.interviewlab.bank.dto.QuestionSaveReq;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.KnowledgeNode;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.KnowledgeNodeMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.QuestionTagMapper;
import com.interviewlab.bank.integration.BankAuditReporter;
import com.interviewlab.bank.service.qc.QcRuleEngine;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理端题目服务单测（B14/B15 机检阻断与撞键、B16 上架门禁、B17 删除保护，
 * 07 §5 上架门禁「qc_status=1 且 quality_score ≥80」）。
 */
class QuestionAdminServiceTest {

    private QuestionMapper questionMapper;
    private QuestionTagMapper questionTagMapper;
    private com.interviewlab.bank.mapper.RouteStageItemMapper routeStageItemMapper;
    private com.interviewlab.bank.mapper.CollectionItemMapper collectionItemMapper;
    private CategoryMapper categoryMapper;
    private KnowledgeNodeMapper knowledgeNodeMapper;
    private TaxonomyService taxonomyService;
    private QuestionContentService questionContentService;
    private QcIssueService qcIssueService;
    private BankAuditReporter auditReporter;
    private QuestionAdminService service;

    private static final UserPrincipal ADMIN = new UserPrincipal(9L, "admin", "ADMIN");

    private static final String LONG_DEEP = "深度解析占位文本用于满足三百字最低长度门槛。".repeat(30);

    @BeforeEach
    void setUp() {
        questionMapper = mock(QuestionMapper.class);
        questionTagMapper = mock(QuestionTagMapper.class);
        routeStageItemMapper = mock(com.interviewlab.bank.mapper.RouteStageItemMapper.class);
        collectionItemMapper = mock(com.interviewlab.bank.mapper.CollectionItemMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        knowledgeNodeMapper = mock(KnowledgeNodeMapper.class);
        taxonomyService = mock(TaxonomyService.class);
        questionContentService = mock(QuestionContentService.class);
        qcIssueService = mock(QcIssueService.class);
        auditReporter = mock(BankAuditReporter.class);
        BankServiceProperties properties = new BankServiceProperties();
        properties.getQc().setSiteWords(new java.util.ArrayList<>(QcRuleEngine.DEFAULT_SITE_WORDS));
        properties.getQc().setVersionAssertWords(new java.util.ArrayList<>(QcRuleEngine.DEFAULT_VERSION_ASSERT_WORDS));
        service = new QuestionAdminService(questionMapper, questionTagMapper, routeStageItemMapper,
                collectionItemMapper, categoryMapper, knowledgeNodeMapper, new QuestionKeys(),
                taxonomyService, questionContentService, qcIssueService,
                QcRuleEngine.withDefaults(), properties, auditReporter);
    }

    private void stubHappyTaxonomy() {
        Position java = new Position();
        java.setId(1L);
        java.setCode("java");
        java.setQuestionTarget(500);
        when(taxonomyService.resolvePosition("java")).thenReturn(java);
        Category collections = new Category();
        collections.setId(11L);
        collections.setSlug("collections");
        when(taxonomyService.resolveCategory(1L, "collections")).thenReturn(collections);
        KnowledgeNode hashmap = new KnowledgeNode();
        hashmap.setId(102L);
        hashmap.setSlug("hashmap");
        when(taxonomyService.resolveKnowledge(1L, "hashmap")).thenReturn(hashmap);
        when(taxonomyService.knowledgeNodesOfPosition(1L)).thenReturn(List.of(hashmap));
        com.interviewlab.bank.entity.Tag alibaba = new com.interviewlab.bank.entity.Tag();
        alibaba.setId(1L);
        alibaba.setName("阿里巴巴");
        when(taxonomyService.resolveEnterpriseTag(1L, "阿里巴巴")).thenReturn(alibaba);
    }

    private static QuestionSaveReq validReq() {
        return new QuestionSaveReq("java", "collections", "hashmap",
                "手工建题的合法标题是什么？", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, "```java\nint a = 1;\n```", null,
                List.of(new com.interviewlab.bank.dto.FollowUpVO("追问怎么落地？", "给步骤")),
                null, List.of("hashmap"), 2, 2, null, List.of("阿里巴巴"), 0);
    }

    @Test
    void create_should_block_r03_when_java_code_example_missing() {
        stubHappyTaxonomy();
        QuestionSaveReq req = new QuestionSaveReq("java", "collections", "hashmap",
                "手工建题缺代码的标题是什么？", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, null, null,
                List.of(new com.interviewlab.bank.dto.FollowUpVO("追问怎么落地？", "给步骤")),
                null, null, 2, 2, null, null, 0);
        assertThatThrownBy(() -> service.create(req, ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1103);
        verify(questionMapper, never()).insert(any(Question.class));
    }

    @Test
    void create_should_throw_b4101_when_biz_key_conflicts() {
        stubHappyTaxonomy();
        Question existing = new Question();
        existing.setId(77L);
        when(questionContentService.findByBizKey(any())).thenReturn(existing);
        assertThatThrownBy(() -> service.create(validReq(), ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B4101);
    }

    @Test
    void create_should_insert_draft_with_biz_key_and_recompute() {
        stubHappyTaxonomy();
        when(questionContentService.findByBizKey(any())).thenReturn(null);
        when(questionContentService.rebuildQuestionTags(anyLong(), anyLong(), any()))
                .thenReturn(java.util.Set.of(1L));
        when(questionMapper.insert(any(Question.class))).thenAnswer(inv -> {
            inv.getArgument(0, Question.class).setId(42L);   // 模拟 DB 自增回填
            return 1;
        });
        Long id = service.create(validReq(), ADMIN, "10.0.0.1");
        assertThat(id).isNotNull();
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).insert(captor.capture());
        Question saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(2);          // 手工建题显式草稿
        assertThat(saved.getQcStatus()).isEqualTo(0);
        assertThat(saved.getBizKey()).hasSize(64);
        assertThat(saved.getCreatedBy()).isEqualTo(9L);
        verify(qcIssueService).recompute(id);
        verify(auditReporter).reportAsync(org.mockito.ArgumentMatchers.eq(ADMIN),
                org.mockito.ArgumentMatchers.eq("QUESTION_CREATE"),
                org.mockito.ArgumentMatchers.eq(id), any(), any());
    }

    @Test
    void create_should_run_machine_check_exactly_once() {
        // rev F6：verdict 单次计算——机检引擎对同一条目只执行一次（3 次重复机检已消除）
        stubHappyTaxonomy();
        when(questionContentService.findByBizKey(any())).thenReturn(null);
        when(questionContentService.rebuildQuestionTags(anyLong(), anyLong(), any()))
                .thenReturn(java.util.Set.of());
        when(questionMapper.insert(any(Question.class))).thenAnswer(inv -> {
            inv.getArgument(0, Question.class).setId(43L);
            return 1;
        });
        QcRuleEngine engine = mock(QcRuleEngine.class);
        when(engine.check(any(), any())).thenReturn(new com.interviewlab.bank.service.qc.QcVerdict(
                List.of(), List.of(), 2));
        BankServiceProperties properties = new BankServiceProperties();
        QuestionAdminService spied = new QuestionAdminService(questionMapper, questionTagMapper,
                routeStageItemMapper, collectionItemMapper, categoryMapper, knowledgeNodeMapper,
                new QuestionKeys(), taxonomyService, questionContentService, qcIssueService,
                engine, properties, auditReporter);
        spied.create(validReq(), ADMIN, null);
        verify(engine, times(1)).check(any(), any());
    }

    @Test
    void create_should_map_duplicate_key_to_b4101() {
        // 先查后插并发窗口撞 uk_biz_key：DuplicateKeyException → 409 B4101（rev F5/S9）
        stubHappyTaxonomy();
        when(questionContentService.findByBizKey(any())).thenReturn(null);
        when(questionMapper.insert(any(Question.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_biz_key"));
        assertThatThrownBy(() -> service.create(validReq(), ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B4101);
    }

    @Test
    void update_should_map_duplicate_key_to_b4101() {
        stubHappyTaxonomy();
        Question entity = new Question();
        entity.setId(5L);
        entity.setStatus(2);
        entity.setDeepAnalysis(LONG_DEEP);
        when(questionMapper.selectById(5L)).thenReturn(entity);
        when(questionContentService.findByBizKey(any())).thenReturn(entity);   // 自己持有键
        when(questionMapper.updateById(any(Question.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_biz_key"));
        assertThatThrownBy(() -> service.update(5, validReq(), ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B4101);
    }

    @Test
    void create_should_throw_b1101_for_unknown_position() {
        when(taxonomyService.resolvePosition("ghost")).thenReturn(null);
        assertThatThrownBy(() -> service.create(validReq(), ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1101);
    }

    @Test
    void create_should_block_reserved_position_with_r10_message() {
        Position reserved = new Position();
        reserved.setId(3L);
        reserved.setCode("test");
        reserved.setQuestionTarget(0);
        when(taxonomyService.resolvePosition("test")).thenReturn(reserved);
        QuestionSaveReq req = new QuestionSaveReq("test", "collections", null,
                "预留岗位建题的标题是什么？", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, null, null,
                List.of(new com.interviewlab.bank.dto.FollowUpVO("问", null)),
                null, null, 2, 2, null, null, 0);
        org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> service.create(req, ADMIN, null), BizException.class);
        BizException ex = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> service.create(req, ADMIN, null), BizException.class);
        assertThat(ex).isNotNull();
        assertThat(ex).hasMessageContaining("[R10]");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.B1103);
    }

    @Test
    void update_should_throw_b3101_when_question_missing() {
        when(questionMapper.selectById(404L)).thenReturn(null);
        assertThatThrownBy(() -> service.update(404, validReq(), ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3101);
    }

    @Test
    void update_should_preserve_status_and_reset_qc() {
        stubHappyTaxonomy();
        Question entity = new Question();
        entity.setId(5L);
        entity.setStatus(1);
        entity.setViewCount(12);
        entity.setDeepAnalysis(LONG_DEEP);
        when(questionMapper.selectById(5L)).thenReturn(entity);
        when(questionContentService.findByBizKey(any())).thenReturn(entity);   // 自己持有键
        when(questionContentService.rebuildQuestionTags(anyLong(), anyLong(), any()))
                .thenReturn(java.util.Set.of());
        service.update(5, validReq(), ADMIN, null);
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(1);     // 库内 status 保留
        assertThat(captor.getValue().getQcStatus()).isEqualTo(0);   // 内容变更重检
        verify(qcIssueService).recompute(5L);
    }

    // ==================== B16 ====================

    private Question draft(long id, Integer qcStatus, Integer score) {
        Question q = new Question();
        q.setId(id);
        q.setTitle("t");
        q.setStatus(2);
        q.setQcStatus(qcStatus);
        q.setQualityScore(score);
        return q;
    }

    @Test
    void b16_should_reject_illegal_status_value() {
        assertThatThrownBy(() -> service.updateStatus(1L, 3, ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
    }

    @Test
    void b16_should_enforce_publish_gate_with_b1103() {
        when(questionMapper.selectById(6L)).thenReturn(draft(6L, 2, 85));
        assertThatThrownBy(() -> service.updateStatus(6L, 1, ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1103);

        when(questionMapper.selectById(7L)).thenReturn(draft(7L, 1, 79));
        assertThatThrownBy(() -> service.updateStatus(7L, 1, ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1103);
        verify(questionMapper, never()).updateById(any(Question.class));
    }

    @Test
    void b16_should_enforce_publish_gate_on_offline_to_live_path() {
        // rev S2 绕过路径封堵：质检不达标题 2→0 后再 0→1 同样过门禁（任意非上架态 →1）
        Question offline = draft(12L, 2, 60);
        offline.setStatus(0);
        when(questionMapper.selectById(12L)).thenReturn(offline);
        assertThatThrownBy(() -> service.updateStatus(12L, 1, ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1103);
        verify(questionMapper, never()).updateById(any(Question.class));

        // 反例：0→1 且 qc 通过 → 放行
        Question offlineOk = draft(13L, 1, 100);
        offlineOk.setStatus(0);
        when(questionMapper.selectById(13L)).thenReturn(offlineOk);
        service.updateStatus(13L, 1, ADMIN, null);
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(1);
    }

    @Test
    void b16_should_allow_publish_when_qc_passed_and_score_gte_80() {
        when(questionMapper.selectById(8L)).thenReturn(draft(8L, 1, 100));
        service.updateStatus(8L, 1, ADMIN, null);
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(1);
        verify(auditReporter).reportAsync(org.mockito.ArgumentMatchers.eq(ADMIN),
                org.mockito.ArgumentMatchers.eq("QUESTION_STATUS"),
                org.mockito.ArgumentMatchers.eq(8L), any(), any());
    }

    // ==================== B17 ====================

    @Test
    void b17_should_throw_b3101_missing_and_b4104_online_semantics() {
        when(questionMapper.selectById(9L)).thenReturn(null);
        assertThatThrownBy(() -> service.delete(9L, ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3101);

        Question online = draft(10L, 1, 100);
        online.setStatus(1);
        when(questionMapper.selectById(10L)).thenReturn(online);
        assertThatThrownBy(() -> service.delete(10L, ADMIN, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B4104);
        verify(questionMapper, never()).deleteById(anyLong());
    }

    @Test
    void b17_should_delete_question_and_associations() {
        Question offline = draft(11L, 1, 100);
        offline.setStatus(0);
        when(questionMapper.selectById(11L)).thenReturn(offline);
        when(questionTagMapper.selectList(any())).thenReturn(List.of());
        service.delete(11L, ADMIN, null);
        verify(questionTagMapper).delete(any());
        // rev F1/S3：路线/题单条目随删（防孤儿条目与 B8/B10 vs B9/B11 计数漂移）
        verify(routeStageItemMapper).delete(any());
        verify(collectionItemMapper).delete(any());
        verify(qcIssueService).deleteByQuestion(11L);
        verify(questionMapper).deleteById(11L);
        verify(auditReporter).reportAsync(org.mockito.ArgumentMatchers.eq(ADMIN),
                org.mockito.ArgumentMatchers.eq("QUESTION_DELETE"),
                org.mockito.ArgumentMatchers.eq(11L), any(), any());
    }
}
