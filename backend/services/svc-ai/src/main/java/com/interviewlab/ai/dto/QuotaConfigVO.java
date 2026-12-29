package com.interviewlab.ai.dto;

/** I13 配置视图：{chatDailyLimit, interviewDailyLimit}。 */
public record QuotaConfigVO(int chatDailyLimit, int interviewDailyLimit) {
}
