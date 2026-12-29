package com.interviewlab.user.service;

import com.interviewlab.api.contract.dto.UserRefDTO;
import com.interviewlab.api.contract.dto.UserStatsSummaryDTO;
import com.interviewlab.api.contract.dto.UserTrendDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * internal 服务（A16~A18）：批量按入参序返回、统计汇总、趋势 0 填充与 days 边界。
 */
class UserInternalServiceTest {

    private SysUserMapper sysUserMapper;
    private UserInternalService service;

    @BeforeEach
    void setUp() {
        sysUserMapper = Mockito.mock(SysUserMapper.class);
        service = new UserInternalService(sysUserMapper);
    }

    private SysUser user(long id, String username) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(username + "-nick");
        user.setRole("USER");
        user.setStatus(1);
        return user;
    }

    @Test
    void should_batch_return_in_input_order_and_skip_missing() {
        given(sysUserMapper.selectBatchIds(any())).willReturn(
                List.of(user(3L, "c"), user(1L, "a")));

        List<UserRefDTO> refs = service.batchUsers("1,3,99,2");

        // 缺失 id（99/2 不存在）跳过；顺序按入参
        assertThat(refs).extracting(UserRefDTO::id).containsExactly(1L, 3L);
        assertThat(refs.get(0)).isEqualTo(new UserRefDTO(1L, "a", "a-nick", "USER", 1));
    }

    @Test
    void should_batch_reject_blank_or_invalid_ids_g0101() {
        assertThatThrownBy(() -> service.batchUsers(null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> service.batchUsers("  "))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.batchUsers("1,abc"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.batchUsers("1,-2"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void should_batch_reject_more_than_max_batch_ids_g0101_with_boundary_pass() {
        // >500 → G0101（rev-qual R1：MAX_BATCH_IDS 防内部误用全表拉取）
        String over = java.util.stream.LongStream.rangeClosed(1, UserInternalService.MAX_BATCH_IDS + 1L)
                .mapToObj(String::valueOf)
                .collect(java.util.stream.Collectors.joining(","));
        assertThatThrownBy(() -> service.batchUsers(over))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));

        // 边界 500 条放行
        String atLimit = java.util.stream.LongStream.rangeClosed(1, UserInternalService.MAX_BATCH_IDS)
                .mapToObj(String::valueOf)
                .collect(java.util.stream.Collectors.joining(","));
        given(sysUserMapper.selectBatchIds(any())).willReturn(List.of());
        assertThat(service.batchUsers(atLimit)).isEmpty();
    }

    @Test
    void should_summary_count_total_new_today_disabled() {
        given(sysUserMapper.selectCount(any())).willReturn(12L, 3L, 2L);

        UserStatsSummaryDTO summary = service.statsSummary();

        assertThat(summary.total()).isEqualTo(12L);
        assertThat(summary.newToday()).isEqualTo(3L);
        assertThat(summary.disabledCount()).isEqualTo(2L);
    }

    @Test
    void should_trend_zero_fill_consecutive_days() {
        String today = LocalDate.now().toString();
        String yesterday = LocalDate.now().minusDays(1).toString();
        given(sysUserMapper.selectMaps(any())).willReturn(
                List.of(Map.of("stat_date", yesterday, "cnt", 5L)));

        List<UserTrendDTO> trend = service.statsTrend(3);

        assertThat(trend).hasSize(3);
        assertThat(trend.get(0).date()).isEqualTo(LocalDate.now().minusDays(2).toString());
        assertThat(trend.get(0).newUsers()).isEqualTo(0L);
        assertThat(trend.get(1).date()).isEqualTo(yesterday);
        assertThat(trend.get(1).newUsers()).isEqualTo(5L);
        assertThat(trend.get(2).date()).isEqualTo(today);
        assertThat(trend.get(2).newUsers()).isEqualTo(0L);
    }

    @Test
    void should_trend_reject_days_out_of_range_g0101() {
        assertThatThrownBy(() -> service.statsTrend(0))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> service.statsTrend(91))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.statsTrend(null))
                .isInstanceOf(BizException.class);
        // 上界 90 合法
        given(sysUserMapper.selectMaps(any())).willReturn(List.of());
        assertThat(service.statsTrend(90)).hasSize(90);
    }
}
