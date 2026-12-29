package com.interviewlab.ai.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/** I5 消息项：{id,role,content,createdAt}（role ∈ user/assistant/system）。 */
public record MessageVO(Long id, String role, String content,
                        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt) {
}
