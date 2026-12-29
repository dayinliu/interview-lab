package com.interviewlab.ai.dto;

/** I2 配额总览：{chat:{used,limit}, interview:{used,limit}}。 */
public record QuotaVO(QuotaUsageVO chat, QuotaUsageVO interview) {
}
