package com.interviewlab.ai.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** I13 PUT 配额配置请求：{chatDailyLimit?, interviewDailyLimit?}（1~999）。 */
public record QuotaConfigReq(@Min(1) @Max(999) Integer chatDailyLimit,
                             @Min(1) @Max(999) Integer interviewDailyLimit) {
}
