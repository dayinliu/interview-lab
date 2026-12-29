package com.interviewlab.exam.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 自评加权评分公式（05 §5.4.5 E6/E8 契约的纯算法抽取，06 §2 必测）：
 * <pre>
 * 每题权重 selfRating → {0:0, 1:0.6, 2:1}；未评（-1）按 0 计入。
 * score = Σ(10×weight) / 题数 × 10   （百分制，保留 1 位小数）
 * </pre>
 * 全部 rating=2 → 100.0；全部 rating=1 → 60.0；全部 rating=0/未评 → 0.0。
 */
public final class ScoreCalculator {

    /** rating=1（模糊）的得分权重。 */
    public static final double WEIGHT_PARTIAL = 0.6;

    /** rating=2（掌握）的得分权重。 */
    public static final double WEIGHT_FULL = 1.0;

    private ScoreCalculator() {
    }

    /** 单题权重（rating ∈ -1/0/1/2；越界值一律按 0 权重计入，契约「未评分按 0 计入」口径）。 */
    public static double weight(int selfRating) {
        return switch (selfRating) {
            case 2 -> WEIGHT_FULL;
            case 1 -> WEIGHT_PARTIAL;
            // 0 不会 / -1 未评 → 0 计入（契约：未评分按 0 计入）
            default -> 0.0;
        };
    }

    /**
     * 百分制总分（1 位小数，HALF_UP）。题数为 0 时返回 0.0（零除保护）。
     *
     * @param selfRatings 全部题目的自评分（含 -1 未评）
     */
    public static BigDecimal score(List<Integer> selfRatings) {
        if (selfRatings == null || selfRatings.isEmpty()) {
            return BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP);
        }
        double sum = 0.0;
        for (Integer rating : selfRatings) {
            sum += 10.0 * weight(rating == null ? RATING_SENTINEL : rating);
        }
        double percent = sum / selfRatings.size() * 10.0;
        return BigDecimal.valueOf(percent).setScale(1, RoundingMode.HALF_UP);
    }

    private static final int RATING_SENTINEL = -1;

    /**
     * 分类得分率（0~100，1 位小数，HALF_UP）：Σweight/题数×100。题数 0 → 0.0（零除保护）。
     */
    public static double categoryRate(List<Integer> selfRatings) {
        if (selfRatings == null || selfRatings.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (Integer rating : selfRatings) {
            sum += weight(rating == null ? RATING_SENTINEL : rating);
        }
        return round1(sum / selfRatings.size() * 100.0);
    }

    /** 1 位小数取整（四舍五入）。 */
    public static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
