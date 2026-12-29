package com.interviewlab.ai.dto;

import jakarta.validation.constraints.NotBlank;

/** I10 应答请求：{content≤2000字}。 */
public record InterviewReplyReq(@NotBlank String content) {
}
