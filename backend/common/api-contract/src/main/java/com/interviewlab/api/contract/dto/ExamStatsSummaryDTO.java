package com.interviewlab.api.contract.dto;

/** E13 考试统计汇总。 */
public record ExamStatsSummaryDTO(long attemptTotal, long todayAttempts, long ongoingCount) {
}
