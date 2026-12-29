package com.interviewlab.ai.dto;

/** I7 done 载荷：{sessionId, messageId, chatUsed}（messageId=assistant 消息 id）。 */
public record ChatDoneVO(Long sessionId, Long messageId, long chatUsed) {
}
