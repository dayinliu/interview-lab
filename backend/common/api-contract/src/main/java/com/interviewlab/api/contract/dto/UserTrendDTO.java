package com.interviewlab.api.contract.dto;

/** A18 用户趋势点（date=yyyy-MM-dd）。 */
public record UserTrendDTO(String date, long newUsers) {
}
