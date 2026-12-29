package com.interviewlab.bank.service;

import com.interviewlab.bank.dto.CategorySaveReq;
import com.interviewlab.bank.dto.PositionSaveReq;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.KnowledgeNodeMapper;
import com.interviewlab.bank.mapper.PositionMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.TagMapper;
import com.interviewlab.common.web.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 体系服务单测（B1~B3 读取、B23~B26 管理面错误码、B4103 删除保护）。
 */
class TaxonomyServiceTest {

    private PositionMapper positionMapper;
    private CategoryMapper categoryMapper;
    private KnowledgeNodeMapper knowledgeNodeMapper;
    private TagMapper tagMapper;
    private QuestionMapper questionMapper;
    private TaxonomyService service;

    @BeforeEach
    void setUp() {
        positionMapper = mock(PositionMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        knowledgeNodeMapper = mock(KnowledgeNodeMapper.class);
        tagMapper = mock(TagMapper.class);
        questionMapper = mock(QuestionMapper.class);
        service = new TaxonomyService(positionMapper, categoryMapper, knowledgeNodeMapper,
                tagMapper, questionMapper);
    }

    private static Position position(long id, String code, int target) {
        Position p = new Position();
        p.setId(id);
        p.setCode(code);
        p.setName(code);
        p.setQuestionTarget(target);
        p.setStatus(1);
        p.setSortOrder(0);
        return p;
    }

    @Test
    void require_position_by_code_should_throw_b1101_when_unknown() {
        when(positionMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.requirePositionByCode("nope"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode().name())
                .isEqualTo("B1101");
    }

    @Test
    void list_positions_should_attach_live_question_counts() {
        when(positionMapper.selectList(any())).thenReturn(List.of(position(1, "java", 500)));
        when(questionMapper.countLiveByPosition()).thenReturn(
                List.of(Map.of("pid", 1L, "cnt", 27L)));
        var result = service.listPositions();
        assertThat(result).hasSize(1);
        assertThat(result.get(0).questionCount()).isEqualTo(27);
        assertThat(result.get(0).questionTarget()).isEqualTo(500);
    }

    @Test
    void knowledge_tree_should_throw_b3102_when_category_missing() {
        when(positionMapper.selectOne(any())).thenReturn(position(1, "java", 500));
        when(categoryMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.knowledgeTree("java", "no-such"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode().name())
                .isEqualTo("B3102");
    }

    @Test
    void create_position_should_throw_b4105_when_code_duplicated() {
        when(positionMapper.selectCount(any())).thenReturn(1L);
        PositionSaveReq req = new PositionSaveReq("java", "Java", null, null, 500, 0);
        assertThatThrownBy(() -> service.createPosition(req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode().name())
                .isEqualTo("B4105");
    }

    @Test
    void create_position_should_set_status_active_and_defaults() {
        when(positionMapper.selectCount(any())).thenReturn(0L);
        PositionSaveReq req = new PositionSaveReq("qa", "测试岗", null, null, null, null);
        service.createPosition(req);
        ArgumentCaptor<Position> captor = ArgumentCaptor.forClass(Position.class);
        verify(positionMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(1);
        assertThat(captor.getValue().getQuestionTarget()).isZero();
        assertThat(captor.getValue().getSortOrder()).isZero();
    }

    @Test
    void update_position_should_throw_b3102_when_missing() {
        when(positionMapper.selectById(99L)).thenReturn(null);
        PositionSaveReq req = new PositionSaveReq("java", "Java", null, null, 500, 0);
        assertThatThrownBy(() -> service.updatePosition(99, req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode().name())
                .isEqualTo("B3102");
    }

    @Test
    void delete_category_should_throw_b4103_when_questions_exist() {
        Category category = new Category();
        category.setId(11L);
        when(categoryMapper.selectById(11L)).thenReturn(category);
        when(questionMapper.selectCount(any())).thenReturn(3L);
        assertThatThrownBy(() -> service.deleteCategory(11))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode().name())
                .isEqualTo("B4103");
        verify(knowledgeNodeMapper, never()).delete(any());
    }

    @Test
    void delete_category_should_remove_child_knowledge_when_empty() {
        Category category = new Category();
        category.setId(11L);
        when(categoryMapper.selectById(11L)).thenReturn(category);
        when(questionMapper.selectCount(any())).thenReturn(0L);
        service.deleteCategory(11);
        verify(knowledgeNodeMapper).delete(any());
        verify(categoryMapper).deleteById(11L);
    }

    @Test
    void create_category_should_require_existing_position() {
        when(positionMapper.selectById(9L)).thenReturn(null);
        CategorySaveReq req = new CategorySaveReq(9L, "名", "slug", null, null, 0, 0);
        assertThatThrownBy(() -> service.createCategory(9, req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode().name())
                .isEqualTo("B3102");
    }

    @Test
    void list_categories_should_map_live_counts() {
        when(positionMapper.selectOne(any())).thenReturn(position(1, "java", 500));
        Category c = new Category();
        c.setId(11L);
        c.setSlug("collections");
        c.setName("集合");
        c.setQuestionTarget(45);
        c.setSortOrder(1);
        when(categoryMapper.selectList(any())).thenReturn(List.of(c));
        when(questionMapper.countLiveByCategory()).thenReturn(List.of(Map.of("cid", 11L, "cnt", 9L)));
        var result = service.listCategories("java");
        assertThat(result.get(0).questionCount()).isEqualTo(9);
        assertThat(result.get(0).questionTarget()).isEqualTo(45);
    }

    @Test
    void resolve_helpers_should_return_null_for_blank_input() {
        assertThat(service.resolvePosition(null)).isNull();
        assertThat(service.resolveCategory(1L, " ")).isNull();
        assertThat(service.resolveKnowledge(1L, null)).isNull();
        assertThat(service.resolveEnterpriseTag(1L, " ")).isNull();
    }
}
