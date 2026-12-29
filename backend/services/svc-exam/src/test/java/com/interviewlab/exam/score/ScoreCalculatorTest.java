package com.interviewlab.exam.score;

import com.interviewlab.exam.service.ScoreCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 自评加权评分公式单测（06 §2 必测清单：0/1/2 → 0/0.6/1、未评按 0 计入、
 * 百分制 1 位小数、零除保护；门禁：算法类行覆盖 ≥80%）。
 */
class ScoreCalculatorTest {

    @Test
    void weight_mapping_must_match_frozen_formula() {
        // 契约公式：selfRating → {0:0, 1:0.6, 2:1}
        assertThat(ScoreCalculator.weight(0)).isEqualTo(0.0);
        assertThat(ScoreCalculator.weight(1)).isEqualTo(0.6);
        assertThat(ScoreCalculator.weight(2)).isEqualTo(1.0);
        // 未评（-1）按 0 计入
        assertThat(ScoreCalculator.weight(-1)).isZero();
    }

    @Test
    void all_mastered_must_score_100() {
        assertThat(ScoreCalculator.score(List.of(2, 2, 2, 2))).isEqualByComparingTo(new BigDecimal("100.0"));
    }

    @Test
    void all_fuzzy_must_score_60() {
        // Σ(10×0.6)=6/4 题×10 = 60.0（HALF_UP）
        assertThat(ScoreCalculator.score(List.of(1, 1, 1, 1))).isEqualByComparingTo(new BigDecimal("60.0"));
    }

    @Test
    void all_unrated_must_score_0() {
        // 未评分按 0 计入（05 E6 契约）
        assertThat(ScoreCalculator.score(List.of(-1, -1))).isEqualByComparingTo(new BigDecimal("0.0"));
        assertThat(ScoreCalculator.score(List.of(0, 0))).isEqualByComparingTo(new BigDecimal("0.0"));
    }

    @Test
    void mixed_ratings_must_be_weighted_percentage() {
        // 2,1,0,-1 → Σ(10×(1+0.6+0+0))/4×10 = 40.0
        assertThat(ScoreCalculator.score(List.of(2, 1, 0, -1)))
                .isEqualByComparingTo(new BigDecimal("40.0"));
        // 2,2,1 → Σ(10×2.6)/3×10 = 86.666…→ 86.7（HALF_UP 1 位）
        assertThat(ScoreCalculator.score(List.of(2, 2, 1)))
                .isEqualByComparingTo(new BigDecimal("86.7"));
    }

    @Test
    void empty_list_must_score_zero_without_exception() {
        // 零除保护：无题目 → 0.0
        assertThat(ScoreCalculator.score(List.of())).isEqualByComparingTo(new BigDecimal("0.0"));
        assertThat(ScoreCalculator.score(null)).isEqualByComparingTo(new BigDecimal("0.0"));
    }

    @Test
    void category_rate_must_be_percentage_of_weights() {
        // 全掌握 → 100.0；全模糊 → 60.0；混合 2,0 → 50.0
        assertThat(ScoreCalculator.categoryRate(List.of(2, 2))).isEqualTo(100.0);
        assertThat(ScoreCalculator.categoryRate(List.of(1, 1))).isEqualTo(60.0);
        assertThat(ScoreCalculator.categoryRate(List.of(2, 0))).isEqualTo(50.0);
        assertThat(ScoreCalculator.categoryRate(List.of(-1))).isEqualTo(0.0);
        assertThat(ScoreCalculator.categoryRate(List.of())).isEqualTo(0.0);
    }

    @Test
    void round1_must_round_half_up() {
        assertThat(ScoreCalculator.round1(33.3333)).isEqualTo(33.3);
        assertThat(ScoreCalculator.round1(66.6666)).isEqualTo(66.7);
        assertThat(ScoreCalculator.round1(0.05)).isEqualTo(0.1);
    }
}
