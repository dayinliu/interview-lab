package com.interviewlab.learning.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * L11 单题笔记（{@code {noteId,content,updatedAt}}；无笔记 → 404 L3101）。
 */
public record NoteDetailVO(Long noteId, String content,
                           @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime updatedAt) {
}
