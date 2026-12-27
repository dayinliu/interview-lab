package com.interviewlab.api.contract.dto;

/** I14 AI 统计汇总。 */
public record AiStatsSummaryDTO(long todayCalls, long todayTokens, long activeSessions) {
}
