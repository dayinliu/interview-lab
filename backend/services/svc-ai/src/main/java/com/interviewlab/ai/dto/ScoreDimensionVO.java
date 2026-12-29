package com.interviewlab.ai.dto;

/** I12 评分维度项：{name, score, comment}（score 0~100）。 */
public record ScoreDimensionVO(String name, Integer score, String comment) {
}
