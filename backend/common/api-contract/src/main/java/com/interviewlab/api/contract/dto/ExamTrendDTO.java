package com.interviewlab.api.contract.dto;

/** E14 考试趋势点（date=yyyy-MM-dd）。 */
public record ExamTrendDTO(String date, long examAttempts) {
}
