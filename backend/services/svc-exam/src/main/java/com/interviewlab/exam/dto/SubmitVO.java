package com.interviewlab.exam.dto;

import java.math.BigDecimal;

/**
 * E6 交卷返回（{@code {attemptId,score,ratedCount,unratedCount}}）。
 * 未评分按 0 计入 score；未评题可经 E5 补评一次（05 E6「报告页可补评」，补评后
 * score 联动重算——E5/E6 契约内矛盾的取侧口径见 AttemptService 类注）。
 */
public record SubmitVO(Long attemptId, BigDecimal score, int ratedCount, int unratedCount) {
}
