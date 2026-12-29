package com.interviewlab.bank.service;

import com.interviewlab.bank.dto.QuestionIdsReq;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.Route;
import com.interviewlab.bank.entity.RouteStage;
import com.interviewlab.bank.mapper.CollectionItemMapper;
import com.interviewlab.bank.mapper.QuestionCollectionMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.RouteMapper;
import com.interviewlab.bank.mapper.RouteStageItemMapper;
import com.interviewlab.bank.mapper.RouteStageMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 路线/题单服务单测（B3103 缺失语义、B29 批量追加去重与题目存在性、下架题渲染过滤）。
 */
class RouteCollectionServiceTest {

    private RouteMapper routeMapper;
    private RouteStageMapper routeStageMapper;
    private RouteStageItemMapper routeStageItemMapper;
    private QuestionCollectionMapper collectionMapper;
    private CollectionItemMapper collectionItemMapper;
    private QuestionMapper questionMapper;
    private TaxonomyService taxonomyService;
    private RouteCollectionService service;

    @BeforeEach
    void setUp() {
        routeMapper = mock(RouteMapper.class);
        routeStageMapper = mock(RouteStageMapper.class);
        routeStageItemMapper = mock(RouteStageItemMapper.class);
        collectionMapper = mock(QuestionCollectionMapper.class);
        collectionItemMapper = mock(CollectionItemMapper.class);
        questionMapper = mock(QuestionMapper.class);
        taxonomyService = mock(TaxonomyService.class);
        service = new RouteCollectionService(routeMapper, routeStageMapper, routeStageItemMapper,
                collectionMapper, collectionItemMapper, questionMapper, taxonomyService,
                mock(BriefAssembler.class));
    }

    private static Route route(long id) {
        Route r = new Route();
        r.setId(id);
        r.setSlug("java-sprint-30");
        r.setStatus(1);
        return r;
    }

    @Test
    void route_detail_should_throw_b3103_when_unknown_slug() {
        when(routeMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.routeDetail("ghost"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3103);
    }

    @Test
    void add_stage_items_should_throw_b3101_when_question_missing() {
        RouteStage stage = new RouteStage();
        stage.setId(1L);
        when(routeStageMapper.selectById(1L)).thenReturn(stage);
        when(routeStageItemMapper.selectList(any())).thenReturn(List.of());
        when(questionMapper.selectById(999L)).thenReturn(null);
        assertThatThrownBy(() -> service.addStageItems(1L, new QuestionIdsReq(List.of(999L))))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3101);
    }

    @Test
    void add_stage_items_should_deduplicate_and_count_added() {
        RouteStage stage = new RouteStage();
        stage.setId(1L);
        when(routeStageMapper.selectById(1L)).thenReturn(stage);
        when(questionMapper.selectById(any(Long.class))).thenAnswer(inv -> {
            Question q = new Question();
            q.setId(inv.getArgument(0, Long.class));
            q.setStatus(1);
            return q;
        });
        com.interviewlab.bank.entity.RouteStageItem existing = new com.interviewlab.bank.entity.RouteStageItem();
        existing.setStageId(1L);
        existing.setQuestionId(100L);
        existing.setSortOrder(1);
        when(routeStageItemMapper.selectList(any())).thenReturn(List.of(existing));
        var result = service.addStageItems(1L, new QuestionIdsReq(List.of(100L, 101L, 101L, 102L)));
        assertThat(result.added()).isEqualTo(2);   // 100 已存在、101 请求内去重 → 101/102 新增
        verify(routeStageItemMapper, org.mockito.Mockito.times(2))
                .insert(any(com.interviewlab.bank.entity.RouteStageItem.class));
    }

    @Test
    void delete_stage_item_should_throw_b3103_when_missing() {
        when(routeStageItemMapper.selectById(9L)).thenReturn(null);
        assertThatThrownBy(() -> service.deleteStageItem(9L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3103);
    }

    @Test
    void routes_list_should_require_position_code() {
        when(taxonomyService.requirePositionByCode("nope"))
                .thenThrow(new BizException(ErrorCode.B1101));
        assertThatThrownBy(() -> service.listRoutes("nope"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B1101);
    }
}
