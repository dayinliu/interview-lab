package com.interviewlab.api.contract.dto;

/** L19 学习统计汇总。 */
public record LearningStatsSummaryDTO(long activeUsers7d, long learnedTotal, long todayLearned,
                                      long wrongTotal, long favoriteTotal) {
}
