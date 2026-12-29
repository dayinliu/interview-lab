package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.bank.dto.QuestionDetailVO;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.KnowledgeNodeMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.QuestionTagMapper;
import com.interviewlab.bank.mapper.TagMapper;
import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 题库用户面查询单测（B4 筛选校验、B5 权限与下架语义、B6 抽题边界、B7 搜索空参、
 * 05 §2 权限矩阵的服务端二次校验）。
 */
class QuestionQueryServiceTest {

    private QuestionMapper questionMapper;
    private QuestionTagMapper questionTagMapper;
    private CategoryMapper categoryMapper;
    private KnowledgeNodeMapper knowledgeNodeMapper;
    private TagMapper tagMapper;
    private TaxonomyService taxonomyService;
    private BriefAssembler briefAssembler;
    private QuestionQueryService service;

    @BeforeEach
    void setUp() {
        questionMapper = mock(QuestionMapper.class);
        questionTagMapper = mock(QuestionTagMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        knowledgeNodeMapper = mock(KnowledgeNodeMapper.class);
        tagMapper = mock(TagMapper.class);
        taxonomyService = mock(TaxonomyService.class);
        briefAssembler = mock(BriefAssembler.class);
        service = new QuestionQueryService(questionMapper, questionTagMapper, categoryMapper,
                knowledgeNodeMapper, tagMapper, taxonomyService, briefAssembler);
    }

    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    private static Question live(long id) {
        Question q = new Question();
        q.setId(id);
        q.setTitle("题目" + id);
        q.setStatus(1);
        q.setPositionId(1L);
        q.setCategoryId(11L);
        q.setViewCount(0);
        return q;
    }

    private static Position java() {
        Position p = new Position();
        p.setId(1L);
        p.setCode("java");
        p.setQuestionTarget(500);
        return p;
    }

    // ==================== B4 ====================

    @Test
    void b4_should_validate_difficulty_and_frequency_enums() {
        assertThatThrownBy(() -> service.page(new PageReq(1, 20), null, null, null, null,
                null, 5, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1102);
        assertThatThrownBy(() -> service.page(new PageReq(1, 20), null, null, null, null,
                null, null, 0, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1102);
    }

    @Test
    void b4_should_reject_unknown_position_and_illegal_sort() {
        when(taxonomyService.requirePositionByCode("nope")).thenThrow(new BizException(ErrorCode.B1101));
        assertThatThrownBy(() -> service.page(new PageReq(1, 20), "nope", null, null, null,
                null, null, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1101);
        assertThatThrownBy(() -> service.page(new PageReq(1, 20), null, null, null, null,
                null, null, null, "viewCount"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
    }

    @Test
    void b4_should_return_empty_for_unknown_knowledge_and_enterprise_tag() {
        when(knowledgeNodeMapper.selectOne(any())).thenReturn(null);
        when(tagMapper.selectList(any())).thenReturn(List.of());
        PageVO<?> byKnowledge = service.page(new PageReq(1, 20), null, null, "ghost",
                null, null, null, null, null);
        assertThat(byKnowledge.getTotal()).isZero();
        assertThat(byKnowledge.getList()).isEmpty();
        PageVO<?> byTag = service.page(new PageReq(1, 20), null, null, null,
                null, "ghost-company", null, null, null);
        assertThat(byTag.getTotal()).isZero();
    }

    @Test
    void b4_should_throw_b1101_for_category_outside_position() {
        when(taxonomyService.requirePositionByCode("java")).thenReturn(java());
        when(taxonomyService.resolveCategory(1L, "vue3")).thenReturn(null);
        assertThatThrownBy(() -> service.page(new PageReq(1, 20), "java", "vue3", null,
                null, null, null, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1101);
    }

    @Test
    void b4_should_assemble_page_with_default_sort() {
        when(questionMapper.selectPage(any(), any())).thenAnswer(invocation -> {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Question> page = new Page<>(1, 20, 1);
            page.setRecords(List.of(live(7L)));
            return page;
        });
        when(briefAssembler.assemble(any())).thenAnswer(inv -> {
            List<Question> in = inv.getArgument(0);
            return List.of(new com.interviewlab.bank.dto.QuestionBriefVO(in.get(0).getId(), "题目7", 2, 2,
                    List.of(), List.of(), "java", "collections", "hashmap", 0));
        });
        PageVO<?> result = service.page(new PageReq(1, 20), "java", null, null, null,
                null, null, null, null);
        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getList()).hasSize(1);
        assertThat(result.getPage()).isEqualTo(1);
        assertThat(result.getSize()).isEqualTo(20);
    }

    // ==================== B5 ====================

    @Test
    void b5_should_require_login_with_b2101() {
        assertThatThrownBy(() -> service.detail(1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B2101);
        verify(questionMapper, never()).selectById(1L);
    }

    @Test
    void b5_should_throw_b3101_for_missing_or_offline_question() {
        UserContext.set(new UserPrincipal(1L, "alice", "USER"));
        when(questionMapper.selectById(1L)).thenReturn(null);
        assertThatThrownBy(() -> service.detail(1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3101);
        Question offline = live(2L);
        offline.setStatus(0);
        when(questionMapper.selectById(2L)).thenReturn(offline);
        assertThatThrownBy(() -> service.detail(2L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3101);
    }

    @Test
    void b5_should_increment_view_count_and_assemble_detail() {
        UserContext.set(new UserPrincipal(1L, "alice", "USER"));
        Question q = live(3L);
        q.setCategoryId(11L);
        q.setQuickAnswer("这是一条三十字以上的面试速答，用于通过最小长度校验的门槛要求。");
        when(questionMapper.selectById(3L)).thenReturn(q);
        when(briefAssembler.assembleOne(any())).thenReturn(
                new com.interviewlab.bank.dto.QuestionBriefVO(3L, "题目3", 2, 2, List.of(), List.of(),
                        "java", "collections", null, 0));
        when(taxonomyService.knowledgeNodesOfPosition(1L)).thenReturn(List.of());
        QuestionDetailVO detail = service.detail(3L);
        assertThat(detail.id()).isEqualTo(3L);
        assertThat(detail.quickAnswer()).contains("面试速答");
        verify(questionMapper).update(any(), any());
        assertThat(q.getViewCount()).isEqualTo(1);   // 实体内自增（VO 展示位由 brief 桩固定）
    }

    // ==================== B6 ====================

    @Test
    void b6_should_require_login_with_g0201_and_bound_count() {
        assertThatThrownBy(() -> service.random(null, null, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0201);

        UserContext.set(new UserPrincipal(1L, "alice", "USER"));
        assertThatThrownBy(() -> service.random(0, null, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> service.random(51, null, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> service.random(5, null, null, 9))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1102);
    }

    @Test
    void b6_should_throw_b3102_when_category_unknown_and_default_count_five() {
        UserContext.set(new UserPrincipal(1L, "alice", "USER"));
        when(categoryMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.random(5, null, "ghost", null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3102);

        when(questionMapper.sampleRandom(null, null, null, 5)).thenReturn(List.of());
        assertThat(service.random(null, null, null, null)).isEmpty();
    }

    // ==================== B7 ====================

    @Test
    void b7_should_reject_blank_query() {
        assertThatThrownBy(() -> service.search("  ", null, new PageReq(1, 20)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
    }

    @Test
    void b7_should_delegate_to_fulltext_and_assemble() {
        when(questionMapper.countByFulltext("树化", null)).thenReturn(1L);
        when(questionMapper.searchByFulltext("树化", null, 20, 0)).thenReturn(List.of(live(9L)));
        when(briefAssembler.assemble(any())).thenAnswer(inv -> {
            List<Question> in = inv.getArgument(0);
            if (in.isEmpty()) {
                return List.of();
            }
            return List.of(new com.interviewlab.bank.dto.QuestionBriefVO(in.get(0).getId(), "题目9", 2, 2,
                    List.of(), List.of(), "java", "collections", null, 0));
        });
        PageVO<?> result = service.search("树化", null, new PageReq(1, 20));
        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getList()).hasSize(1);

        when(questionMapper.countByFulltext("无", null)).thenReturn(0L);
        assertThat(service.search("无", null, new PageReq(1, 20)).getList()).isEmpty();
    }
}
