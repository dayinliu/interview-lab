package com.interviewlab.ai.dto;

/** I2 单类型当日配额读数 {used, limit}。 */
public record QuotaUsageVO(long used, long limit) {
}
