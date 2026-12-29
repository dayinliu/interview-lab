package com.interviewlab.learning.service;

import java.time.LocalDateTime;

/**
 * SRS 七级间隔复习算法（05 §5.4.4 L15 契约的纯算法抽取，06 §2 必测清单：
 * stage 1→7→毕业、rating 0/1/2 三分支、间隔 1/2/4/7/15/30/60 天）。
 *
 * <p>评分语义（L15 契约原文）：</p>
 * <ul>
 *   <li>rating=0 忘 → stage 重置 1、间隔 1 天，并同步 learn_record.status=2（调用方负责）；</li>
 *   <li>rating=1 模糊 → stage 不变、重复当前间隔；</li>
 *   <li>rating=2 掌握 → stage+1；7 级毕业（stage 保持 7、graduated=true、
 *       nextReviewAt=null、plan 置毕业、learn_record.status=1，由调用方负责）。</li>
 * </ul>
 *
 * <p>无状态、纯函数（输入当前 stage 与评分，输出下一步），便于 ≥80% 变异级单测
 * 与未来 Pitest 定向（06 §2 M7 可选门禁）。</p>
 */
public final class SrsAlgorithm {

    /** SRS 最高阶段（毕业线）。 */
    public static final int MAX_STAGE = 7;

    /** 最低阶段（rating=0 重置落点）。 */
    public static final int MIN_STAGE = 1;

    /** 七级间隔表（天）：stage 1..7 → 1/2/4/7/15/30/60（04 §3.3 DDL COMMENT 冻结）。 */
    static final int[] INTERVAL_DAYS = {1, 2, 4, 7, 15, 30, 60};

    private SrsAlgorithm() {
    }

    /** 当前间隔天数（stage 越界按边界阶段取值，防脏数据击穿数组）。 */
    public static int intervalDays(int stage) {
        int s = clamp(stage);
        return INTERVAL_DAYS[s - 1];
    }

    /**
     * 评分推进（纯函数）：返回下一状态。
     *
     * @param currentStage 当前阶段（1..7，越界按边界钳制）
     * @param rating       0 忘 / 1 模糊 / 2 掌握（调用方已校验枚举）
     */
    public static GradeOutcome grade(int currentStage, int rating, LocalDateTime now) {
        int stage = clamp(currentStage);
        return switch (rating) {
            // 忘：stage 重置 1，间隔 1 天
            case 0 -> new GradeOutcome(MIN_STAGE, now.plusDays(INTERVAL_DAYS[MIN_STAGE - 1]), false);
            // 模糊：stage 不变，重复当前间隔
            case 1 -> new GradeOutcome(stage, now.plusDays(INTERVAL_DAYS[stage - 1]), false);
            // 掌握：stage+1；已在 7 级再「掌握」→ 毕业（stage 封顶 7、无下次时间）。
            // 口径（rev-style A3）：毕业=「完成 stage 7 的复习」，即 stage7+rating2 才毕业；
            // stage6+rating2 仅进入 stage 7，SrsAlgorithmTest 8 例已固化该解读
            case 2 -> {
                int next = stage + 1;
                if (next > MAX_STAGE) {
                    yield new GradeOutcome(MAX_STAGE, null, true);
                }
                yield new GradeOutcome(next, now.plusDays(INTERVAL_DAYS[next - 1]), false);
            }
            default -> throw new IllegalArgumentException("rating 枚举外: " + rating);
        };
    }

    /** 阶段钳制到 1..7（防御脏数据）。 */
    public static int clamp(int stage) {
        if (stage < MIN_STAGE) {
            return MIN_STAGE;
        }
        return Math.min(stage, MAX_STAGE);
    }

    /**
     * 评分推进结果（不可变值对象）：stage / nextReviewAt（毕业为 null）/ graduated。
     */
    public record GradeOutcome(int stage, LocalDateTime nextReviewAt, boolean graduated) {
    }
}
