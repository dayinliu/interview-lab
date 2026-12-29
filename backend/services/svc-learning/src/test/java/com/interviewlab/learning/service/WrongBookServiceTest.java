package com.interviewlab.learning.service;

import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.entity.WrongBook;
import com.interviewlab.learning.integration.BankQuestionGateway;
import com.interviewlab.learning.mapper.WrongBookMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L9 加错并发兜底与状态同步 L1（rev-qual F11 回归）：
 * 预检-插入竞窗下唯一键冲突（DuplicateKeyException）映射 409 L4102
 * （与 L3 收藏 L4101 兜底范式对齐，不再 500）；未解决重复 → L4102；
 * 已解决重开 → wrong_count+1 + learn_record.status=2 同步（D1 不触碰 readCount）。
 */
class WrongBookServiceTest {

    private WrongBookMapper wrongBookMapper;
    private BankQuestionGateway bankGateway;
    private LearnRecordService learnRecordService;
    private WrongBookService wrongBookService;

    @BeforeEach
    void setUp() {
        wrongBookMapper = mock(WrongBookMapper.class);
        bankGateway = mock(BankQuestionGateway.class);
        learnRecordService = mock(LearnRecordService.class);
        wrongBookService = new WrongBookService(wrongBookMapper, bankGateway, learnRecordService);
        when(bankGateway.requireOnShelf(301L)).thenReturn(
                new QuestionSnapDTO(301L, "HashMap 扩容", 2, "java", 3L, "集合", 1));
    }

    @Test
    void add_should_map_concurrent_unique_conflict_to_l4102_not_500() {
        when(wrongBookMapper.selectOne(any())).thenReturn(null);
        when(wrongBookMapper.insert(any(WrongBook.class)))
                .thenThrow(new DuplicateKeyException("uk_user_question"));

        assertThatThrownBy(() -> wrongBookService.add(1L, 301L))
                .as("并发双击预检窗口兜底：唯一键冲突归 409 L4102")
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.L4102));
        // 冲突即回滚语义：不触发 learn_record 同步（同事务将回滚）
        verify(learnRecordService, never()).upsertStatusForSnapshot(anyLong(), any(), anyInt(), anyBoolean());
    }

    @Test
    void add_duplicate_unresolved_should_throw_l4102() {
        WrongBook existing = new WrongBook();
        existing.setUserId(1L);
        existing.setQuestionId(301L);
        existing.setResolved(0);
        when(wrongBookMapper.selectOne(any())).thenReturn(existing);

        assertThatThrownBy(() -> wrongBookService.add(1L, 301L))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.L4102));
    }

    @Test
    void add_reopened_resolved_should_bump_count_and_sync_status2() {
        WrongBook existing = new WrongBook();
        existing.setUserId(1L);
        existing.setQuestionId(301L);
        existing.setWrongCount(1);
        existing.setResolved(1);
        when(wrongBookMapper.selectOne(any())).thenReturn(existing);

        wrongBookService.add(1L, 301L);

        verify(wrongBookMapper).updateById(org.mockito.ArgumentMatchers.argThat((WrongBook row) ->
                row.getResolved() == 0 && row.getWrongCount() == 2));
        verify(learnRecordService).upsertStatusForSnapshot(
                org.mockito.ArgumentMatchers.eq(1L), any(),
                org.mockito.ArgumentMatchers.eq(LearnRecordService.STATUS_REVIEWING),
                org.mockito.ArgumentMatchers.eq(false));
    }
}
