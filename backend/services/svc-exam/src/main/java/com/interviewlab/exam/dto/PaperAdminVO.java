package com.interviewlab.exam.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * E12 管理端试卷列表项（status：1 上架 0 下架；下架后 E1 用户面不可见）。
 */
public record PaperAdminVO(Long id, String name, String mode, String positionCode, Integer totalCount,
                           Integer durationMin, Integer status,
                           @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt) {
}
