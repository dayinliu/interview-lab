package com.interviewlab.ai.dto;

import jakarta.validation.constraints.NotBlank;

/** I4 建会话请求：{type, questionId?, positionCode?}（type ∈ CHAT|INTERVIEW）。 */
public record SessionCreateReq(@NotBlank String type, Long questionId, String positionCode) {
}
