package com.interviewlab.ai.dto;

import jakarta.validation.constraints.NotBlank;

/** I7/I8 问答请求：{sessionId?, questionId?, content≤2000字}。 */
public record ChatStreamReq(Long sessionId, Long questionId, @NotBlank String content) {
}
