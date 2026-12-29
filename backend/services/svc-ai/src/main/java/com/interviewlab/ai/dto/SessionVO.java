package com.interviewlab.ai.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/** I3 会话列表项：{id,type,title,questionId,updatedAt}（时间 yyyy-MM-dd HH:mm:ss，03 §4）。 */
public record SessionVO(Long id, String type, String title, Long questionId,
                        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime updatedAt) {
}
