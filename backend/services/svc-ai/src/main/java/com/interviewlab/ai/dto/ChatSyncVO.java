package com.interviewlab.ai.dto;

/** I8 同步兜底响应：{sessionId, content, chatUsed}。 */
public record ChatSyncVO(Long sessionId, String content, long chatUsed) {
}
