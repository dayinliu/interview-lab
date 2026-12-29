package com.interviewlab.bank.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * B12 管理端题目列表项（05 §5.4.2：
 * {id,title,categorySlug,knowledgeSlug,difficulty,frequency,qcStatus,status,qualityScore,updatedAt}）。
 */
public record QuestionAdminVO(Long id, String title, String categorySlug, String knowledgeSlug,
                              Integer difficulty, Integer frequency, Integer qcStatus, Integer status,
                              Integer qualityScore,
                              @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime updatedAt) {
}
