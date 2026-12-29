package com.interviewlab.learning.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * L11 笔记列表项（PageVO&lt;NoteVO&gt;；字段同 04 §3.3 note 列 camelCase 映射，快照出参命名规则见 05 §5.1）。
 */
public record NoteVO(Long questionId, String title, String positionCode, String content,
                     @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime updatedAt) {
}
