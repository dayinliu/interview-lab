package com.interviewlab.api.contract.dto;

/** A17 用户统计汇总。 */
public record UserStatsSummaryDTO(long total, long newToday, long disabledCount) {
}
