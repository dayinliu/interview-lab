package com.interviewlab.learning.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * L2/L17 收藏项（05 §5.4.4：{@code FavoriteVO{questionId,title,difficulty,positionCode,favoritedAt}}）。
 * title/difficulty/positionCode 为写入时点 bank 快照（04 §4，5.1 节快照字段出参映射规则）。
 */
public record FavoriteVO(Long questionId, String title, Integer difficulty, String positionCode,
                         @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime favoritedAt) {
}
