package com.interviewlab.ai.dto;

import jakarta.validation.constraints.NotBlank;

/** I9 开场请求：{positionCode, difficulty?(1~3 默认 2), rounds?(1~10 默认 5)}。 */
public record InterviewStartReq(@NotBlank String positionCode, Integer difficulty, Integer rounds) {
}
