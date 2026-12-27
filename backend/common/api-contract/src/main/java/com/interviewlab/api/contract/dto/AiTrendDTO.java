package com.interviewlab.api.contract.dto;

/** I15 AI 调用趋势点（date=yyyy-MM-dd）。 */
public record AiTrendDTO(String date, long aiCalls) {
}
