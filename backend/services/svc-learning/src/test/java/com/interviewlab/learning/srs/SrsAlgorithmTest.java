package com.interviewlab.learning.srs;

import com.interviewlab.learning.service.SrsAlgorithm;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SRS 七级间隔算法边界单测（06 §2 必测清单：stage 1→7→毕业、rating 0/1/2 三分支；
 * 门禁：算法类行覆盖 ≥80%）。
 */
class SrsAlgorithmTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 28, 10, 0, 0);

    @Test
    void interval_table_must_match_frozen_seven_levels() {
        // 间隔表冻结：1/2/4/7/15/30/60 天（04 §3.3 DDL COMMENT）
        assertThat(SrsAlgorithm.intervalDays(1)).isEqualTo(1);
        assertThat(SrsAlgorithm.intervalDays(2)).isEqualTo(2);
        assertThat(SrsAlgorithm.intervalDays(3)).isEqualTo(4);
        assertThat(SrsAlgorithm.intervalDays(4)).isEqualTo(7);
        assertThat(SrsAlgorithm.intervalDays(5)).isEqualTo(15);
        assertThat(SrsAlgorithm.intervalDays(6)).isEqualTo(30);
        assertThat(SrsAlgorithm.intervalDays(7)).isEqualTo(60);
    }

    @Test
    void rating0_must_reset_to_stage1_with_1day_and_flag_reviewing() {
        // 忘：任意 stage 重置 1、间隔 1 天、未毕业
        for (int stage = 1; stage <= 7; stage++) {
            SrsAlgorithm.GradeOutcome outcome = SrsAlgorithm.grade(stage, 0, NOW);
            assertThat(outcome.stage()).as("stage %d 重置", stage).isEqualTo(1);
            assertThat(outcome.nextReviewAt()).isEqualTo(NOW.plusDays(1));
            assertThat(outcome.graduated()).isFalse();
        }
    }

    @Test
    void rating1_must_keep_stage_and_repeat_current_interval() {
        // 模糊：stage 不变、重复当前间隔
        SrsAlgorithm.GradeOutcome s3 = SrsAlgorithm.grade(3, 1, NOW);
        assertThat(s3.stage()).isEqualTo(3);
        assertThat(s3.nextReviewAt()).isEqualTo(NOW.plusDays(4));
        assertThat(s3.graduated()).isFalse();

        SrsAlgorithm.GradeOutcome s7 = SrsAlgorithm.grade(7, 1, NOW);
        assertThat(s7.stage()).isEqualTo(7);
        assertThat(s7.nextReviewAt()).isEqualTo(NOW.plusDays(60));
        assertThat(s7.graduated()).isFalse();
    }

    @Test
    void rating2_must_advance_stage_and_use_next_interval() {
        // 掌握：stage+1，取新阶段间隔
        assertThat(SrsAlgorithm.grade(1, 2, NOW).stage()).isEqualTo(2);
        assertThat(SrsAlgorithm.grade(1, 2, NOW).nextReviewAt()).isEqualTo(NOW.plusDays(2));
        assertThat(SrsAlgorithm.grade(4, 2, NOW).stage()).isEqualTo(5);
        assertThat(SrsAlgorithm.grade(4, 2, NOW).nextReviewAt()).isEqualTo(NOW.plusDays(15));
        assertThat(SrsAlgorithm.grade(6, 2, NOW).stage()).isEqualTo(7);
        assertThat(SrsAlgorithm.grade(6, 2, NOW).nextReviewAt()).isEqualTo(NOW.plusDays(60));
        assertThat(SrsAlgorithm.grade(6, 2, NOW).graduated()).isFalse();
    }

    @Test
    void rating2_at_stage7_must_graduate_with_null_next_review() {
        // 7 级毕业：stage 封顶 7、nextReviewAt=null、graduated=true
        SrsAlgorithm.GradeOutcome outcome = SrsAlgorithm.grade(7, 2, NOW);
        assertThat(outcome.stage()).isEqualTo(7);
        assertThat(outcome.nextReviewAt()).isNull();
        assertThat(outcome.graduated()).isTrue();
    }

    @Test
    void full_path_stage1_to_graduation_takes_seven_master_grades() {
        // 全程推演：stage1 起，连续 rating=2 七次毕业
        int stage = 1;
        int grades = 0;
        while (stage <= SrsAlgorithm.MAX_STAGE) {
            SrsAlgorithm.GradeOutcome outcome = SrsAlgorithm.grade(stage, 2, NOW);
            grades++;
            stage = outcome.stage();
            if (outcome.graduated()) {
                break;
            }
        }
        assertThat(grades).isEqualTo(7);
    }

    @Test
    void clamp_must_guard_dirty_stage_data() {
        assertThat(SrsAlgorithm.clamp(0)).isEqualTo(1);
        assertThat(SrsAlgorithm.clamp(-3)).isEqualTo(1);
        assertThat(SrsAlgorithm.clamp(8)).isEqualTo(7);
        assertThat(SrsAlgorithm.clamp(99)).isEqualTo(7);
        assertThat(SrsAlgorithm.clamp(4)).isEqualTo(4);
        assertThat(SrsAlgorithm.intervalDays(0)).isEqualTo(1);
        assertThat(SrsAlgorithm.intervalDays(100)).isEqualTo(60);
    }

    @Test
    void rating_out_of_enum_must_throw_illegal_argument() {
        // 枚举外由服务层映射 L1102；纯算法层防御性抛出
        assertThatThrownBy(() -> SrsAlgorithm.grade(1, 3, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SrsAlgorithm.grade(1, -1, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
