package com.interviewlab.bank.service;

import com.interviewlab.api.contract.dto.BankStatsSummaryDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.ImportBatch;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.ImportBatchMapper;
import com.interviewlab.bank.mapper.PositionMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * internal 服务单测（B31 快照批量、B32 抽样边界、B33 汇总口径、B34 趋势零填充与 days 越界）。
 */
class BankInternalServiceTest {

    private QuestionMapper questionMapper;
    private CategoryMapper categoryMapper;
    private PositionMapper positionMapper;
    private ImportBatchMapper importBatchMapper;
    private BankInternalService.QcIssueStatsPort qcStats;
    private TaxonomyService taxonomyService;
    private BankInternalService service;

    @BeforeEach
    void setUp() {
        questionMapper = mock(QuestionMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        positionMapper = mock(PositionMapper.class);
        importBatchMapper = mock(ImportBatchMapper.class);
        qcStats = mock(BankInternalService.QcIssueStatsPort.class);
        taxonomyService = mock(TaxonomyService.class);
        service = new BankInternalService(questionMapper, categoryMapper, positionMapper,
                importBatchMapper, qcStats, taxonomyService);
    }

    private static Question question(long id, long positionId, long categoryId, int status) {
        Question q = new Question();
        q.setId(id);
        q.setTitle("题目" + id);
        q.setDifficulty(2);
        q.setPositionId(positionId);
        q.setCategoryId(categoryId);
        q.setStatus(status);
        return q;
    }

    @Test
    void b31_should_return_snapshots_in_request_order_and_skip_missing() {
        when(questionMapper.selectBatchIds(any())).thenReturn(
                List.of(question(2L, 1L, 11L, 1), question(1L, 1L, 11L, 2)));
        Category cat = new Category();
        cat.setId(11L);
        cat.setName("集合框架");
        when(categoryMapper.selectBatchIds(any())).thenReturn(List.of(cat));
        Position java = new Position();
        java.setId(1L);
        java.setCode("java");
        when(positionMapper.selectBatchIds(any())).thenReturn(List.of(java));

        List<QuestionSnapDTO> result = service.questionsBatch("1,2,999");
        assertThat(result).hasSize(2);                       // 999 缺失跳过
        assertThat(result.get(0).id()).isEqualTo(1L);        // 按请求顺序
        assertThat(result.get(0).positionCode()).isEqualTo("java");
        assertThat(result.get(0).categoryName()).isEqualTo("集合框架");
        assertThat(result.get(0).status()).isEqualTo(2);     // 任意状态返回，消费方自校验
    }

    @Test
    void b31_should_throw_g0101_for_blank_or_illegal_ids() {
        assertThatThrownBy(() -> service.questionsBatch(" "))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> service.questionsBatch("1;drop"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> service.questionsBatch("-1"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
    }

    @Test
    void b32_should_validate_count_and_return_empty_with_short_for_unknown_position() {
        assertThatThrownBy(() -> service.questionsSample("java", null, null, 0))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> service.questionsSample("java", null, null, 51))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        BankInternalService.SampleResult unknown = service.questionsSample("ghost", null, null, 5);
        assertThat(unknown.items()).isEmpty();
        assertThat(unknown.shortResult()).isTrue();   // 空结果亦显式 short=true（05 B32）
    }

    @Test
    void b32_should_sample_with_category_names_and_short_flags() {
        Position java = new Position();
        java.setId(1L);
        java.setCode("java");
        when(taxonomyService.resolvePosition("java")).thenReturn(java);
        when(questionMapper.sampleRandom(1L, null, null, 3)).thenReturn(
                List.of(question(1L, 1L, 11L, 1)));
        when(questionMapper.sampleRandom(1L, null, null, 1)).thenReturn(
                List.of(question(1L, 1L, 11L, 1)));
        Category cat = new Category();
        cat.setId(11L);
        cat.setName("集合框架");
        when(categoryMapper.selectBatchIds(any())).thenReturn(List.of(cat));
        // 不足：命中 1 < 请求 3 → short=true
        BankInternalService.SampleResult insufficient = service.questionsSample("java", null, null, 3);
        assertThat(insufficient.items()).hasSize(1);
        assertThat(insufficient.items().get(0).categoryName()).isEqualTo("集合框架");
        assertThat(insufficient.shortResult()).isTrue();
        // 足量：命中数 = 请求数 → short=false
        BankInternalService.SampleResult sufficient = service.questionsSample("java", null, null, 1);
        assertThat(sufficient.items()).hasSize(1);
        assertThat(sufficient.shortResult()).isFalse();
    }

    @Test
    void b33_should_aggregate_summary_numbers() {
        when(questionMapper.selectCount(any())).thenReturn(500L);
        Position java = new Position();
        java.setId(1L);
        java.setCode("java");
        when(positionMapper.selectList(any())).thenReturn(List.of(java));
        when(questionMapper.countLiveByPosition()).thenReturn(List.of(Map.of("pid", 1L, "cnt", 27L)));
        when(qcStats.countBlockingPending()).thenReturn(2L);
        ImportBatch batch = new ImportBatch();
        batch.setInsertCount(5);
        batch.setUpdateCount(1);
        batch.setCreatedAt(LocalDateTime.now());
        when(importBatchMapper.selectList(any())).thenReturn(List.of(batch));

        BankStatsSummaryDTO summary = service.statsSummary();
        assertThat(summary.questionTotal()).isEqualTo(500);
        assertThat(summary.byPosition()).containsEntry("java", 27L);
        assertThat(summary.blockingQc()).isEqualTo(2L);
        assertThat(summary.todayImported()).isEqualTo(6L);   // insert + update
    }

    @Test
    void b34_should_zero_fill_trend_and_reject_days_out_of_range() {
        assertThatThrownBy(() -> service.statsTrend(91))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> service.statsTrend(0))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        when(questionMapper.selectMaps(any())).thenReturn(List.of());
        List<?> trend = service.statsTrend(7);
        assertThat(trend).hasSize(7);   // 零填充连续日期
    }
}
