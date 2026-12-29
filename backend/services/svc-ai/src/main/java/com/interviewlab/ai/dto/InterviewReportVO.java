package com.interviewlab.ai.dto;

/** I12 报告视图：{status:SCORING|DONE, scores?, summary?}。 */
public record InterviewReportVO(String status, InterviewScoresVO scores, String summary) {
}
