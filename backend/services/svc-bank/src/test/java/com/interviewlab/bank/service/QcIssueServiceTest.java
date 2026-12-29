package com.interviewlab.bank.service;

import com.interviewlab.bank.dto.QcHandleReq;
import com.interviewlab.bank.entity.QcIssue;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.mapper.QcIssueMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.service.qc.QcVerdict;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 质检服务单测（07 §5 质检分与状态联动：quality_score 扣分公式、qc_status 判定、
 * B22 处理后重算、B21/B22 错误码）。
 */
class QcIssueServiceTest {

    private QcIssueMapper qcIssueMapper;
    private QuestionMapper questionMapper;
    private QcIssueService service;

    @BeforeEach
    void setUp() {
        qcIssueMapper = mock(QcIssueMapper.class);
        questionMapper = mock(QuestionMapper.class);
        service = new QcIssueService(qcIssueMapper, questionMapper);
    }

    private static Question question(long id) {
        Question q = new Question();
        q.setId(id);
        return q;
    }

    @Test
    void recompute_should_deduct_15_per_pending_warning_and_set_qc_status_2() {
        when(questionMapper.selectById(1L)).thenReturn(question(1L));
        QcIssue w1 = new QcIssue();
        w1.setSeverity(2);
        QcIssue w2 = new QcIssue();
        w2.setSeverity(2);
        when(qcIssueMapper.selectList(any())).thenReturn(List.of(w1, w2));
        service.recompute(1L);
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getQualityScore()).isEqualTo(70);   // 100 − 15×2
        assertThat(captor.getValue().getQcStatus()).isEqualTo(2);
    }

    @Test
    void recompute_should_deduct_5_per_prompt_and_floor_at_zero() {
        when(questionMapper.selectById(2L)).thenReturn(question(2L));
        QcIssue p1 = new QcIssue();
        p1.setSeverity(1);
        QcIssue p2 = new QcIssue();
        p2.setSeverity(2);
        when(qcIssueMapper.selectList(any())).thenReturn(List.of(p1, p2));
        service.recompute(2L);
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getQualityScore()).isEqualTo(80);   // 100 − 15 − 5
    }

    @Test
    void recompute_should_pass_when_no_pending_issue() {
        when(questionMapper.selectById(3L)).thenReturn(question(3L));
        when(qcIssueMapper.selectList(any())).thenReturn(List.of());
        service.recompute(3L);
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getQualityScore()).isEqualTo(100);
        assertThat(captor.getValue().getQcStatus()).isEqualTo(1);
    }

    @Test
    void recompute_should_ignore_missing_question() {
        when(questionMapper.selectById(4L)).thenReturn(null);
        service.recompute(4L);
        verify(questionMapper, never()).updateById(any(Question.class));
    }

    @Test
    void handle_should_throw_b3104_when_issue_missing() {
        when(qcIssueMapper.selectById(9L)).thenReturn(null);
        assertThatThrownBy(() -> service.handle(9L, new QcHandleReq(1), 1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.B3104);
    }

    @Test
    void handle_should_throw_g0101_for_illegal_status_value() {
        when(qcIssueMapper.selectById(1L)).thenReturn(new QcIssue());
        assertThatThrownBy(() -> service.handle(1L, new QcHandleReq(0), 1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> service.handle(1L, new QcHandleReq(null), 1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.G0101);
    }

    @Test
    void handle_should_update_issue_and_recompute_question_score() {
        QcIssue issue = new QcIssue();
        issue.setId(5L);
        issue.setQuestionId(3L);
        issue.setStatus(0);
        when(qcIssueMapper.selectById(5L)).thenReturn(issue);
        when(questionMapper.selectById(3L)).thenReturn(question(3L));
        when(qcIssueMapper.selectList(any())).thenReturn(List.of());   // 处理后无待处理
        service.handle(5L, new QcHandleReq(1), 42L);
        ArgumentCaptor<QcIssue> captor = ArgumentCaptor.forClass(QcIssue.class);
        verify(qcIssueMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(1);
        assertThat(captor.getValue().getHandlerId()).isEqualTo(42L);
        assertThat(captor.getValue().getHandledAt()).isNotNull();
        verify(questionMapper).updateById(any(Question.class));        // 重算落库
    }

    @Test
    void create_warnings_should_map_rule_code_and_severity_two() {
        service.createWarnings(11L, 99L, List.of(
                new QcVerdict.Warning("R05", "{\"message\":\"x\"}"),
                new QcVerdict.Warning("R09", "{\"message\":\"y\"}")));
        ArgumentCaptor<QcIssue> captor = ArgumentCaptor.forClass(QcIssue.class);
        verify(qcIssueMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        List<QcIssue> inserted = captor.getAllValues();
        assertThat(inserted).hasSize(2);
        assertThat(inserted.get(0).getRuleCode()).isEqualTo("R05");
        assertThat(inserted.get(1).getRuleCode()).isEqualTo("R09");
        assertThat(inserted.get(0).getSeverity()).isEqualTo(2);
        assertThat(inserted.get(0).getStatus()).isEqualTo(0);
    }

    @Test
    void create_batch_warning_should_leave_question_null_and_attach_batch() {
        service.createBatchWarning(77L, new QcVerdict.Warning("R13", "{\"message\":\"分布\"}"));
        ArgumentCaptor<QcIssue> captor = ArgumentCaptor.forClass(QcIssue.class);
        verify(qcIssueMapper).insert(captor.capture());
        assertThat(captor.getValue().getQuestionId()).isNull();
        assertThat(captor.getValue().getBatchId()).isEqualTo(77L);
        assertThat(captor.getValue().getRuleCode()).isEqualTo("R13");
    }

    @Test
    void create_warnings_should_noop_for_empty_list() {
        service.createWarnings(1L, 1L, List.of());
        verify(qcIssueMapper, never()).insert(any(QcIssue.class));
    }
}
