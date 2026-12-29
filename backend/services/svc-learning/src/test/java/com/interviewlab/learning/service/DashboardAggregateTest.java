package com.interviewlab.learning.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 工作台/仪表盘聚合纯函数单测（06 §2 必测清单：工作台聚合零除保护）。
 */
class DashboardAggregateTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 28);

    private static String d(LocalDate date) {
        return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd").format(date);
    }

    @Test
    void streak_must_be_zero_for_empty_activity() {
        // 零除/空数据保护：无任何活跃 → streak=0，不抛异常
        assertThat(DashboardService.streakDays(new LinkedHashMap<>(), TODAY)).isZero();
    }

    @Test
    void streak_must_count_consecutive_days_ending_today() {
        Map<String, Long> activity = new LinkedHashMap<>();
        activity.put(d(TODAY), 3L);
        activity.put(d(TODAY.minusDays(1)), 1L);
        activity.put(d(TODAY.minusDays(2)), 2L);
        activity.put(d(TODAY.minusDays(4)), 5L); // 断档
        assertThat(DashboardService.streakDays(activity, TODAY)).isEqualTo(3);
    }

    @Test
    void streak_must_survive_when_today_not_active_yet() {
        // 今日尚未学习：连击从昨日回溯（不清零）
        Map<String, Long> activity = new LinkedHashMap<>();
        activity.put(d(TODAY.minusDays(1)), 1L);
        activity.put(d(TODAY.minusDays(2)), 1L);
        assertThat(DashboardService.streakDays(activity, TODAY)).isEqualTo(2);
    }

    @Test
    void streak_must_ignore_zero_count_days() {
        // count=0 的活跃日视为不活跃
        Map<String, Long> activity = new LinkedHashMap<>();
        activity.put(d(TODAY), 0L);
        activity.put(d(TODAY.minusDays(1)), 4L);
        assertThat(DashboardService.streakDays(activity, TODAY)).isEqualTo(1);
    }

    @Test
    void round1_must_round_half_up_to_one_decimal() {
        assertThat(DashboardService.round1(66.6666)).isEqualTo(66.7);
        assertThat(DashboardService.round1(0.0)).isEqualTo(0.0);
        assertThat(DashboardService.round1(100.0)).isEqualTo(100.0);
        assertThat(DashboardService.round1(33.3333)).isEqualTo(33.3);
    }

    @Test
    void learn_status_parser_must_map_enum_and_reject_others() {
        assertThat(LearnRecordService.parseLearnStatus("unlearned")).isZero();
        assertThat(LearnRecordService.parseLearnStatus("learned")).isEqualTo(1);
        assertThat(LearnRecordService.parseLearnStatus("reviewing")).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> LearnRecordService.parseLearnStatus("mastered"))
                .isInstanceOf(com.interviewlab.common.web.BizException.class)
                .extracting(e -> ((com.interviewlab.common.web.BizException) e).getErrorCode())
                .isEqualTo(com.interviewlab.common.web.ErrorCode.L1101);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> LearnRecordService.parseLearnStatus(null))
                .isInstanceOf(com.interviewlab.common.web.BizException.class);
    }
}
