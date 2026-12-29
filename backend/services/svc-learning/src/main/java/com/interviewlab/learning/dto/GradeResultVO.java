package com.interviewlab.learning.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * L15 评分结果（{@code {stage,nextReviewAt,graduated}}）：
 * graduated=true 时 nextReviewAt=null（7 级毕业，无下次复习）。
 */
public record GradeResultVO(Integer stage,
                            @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime nextReviewAt,
                            boolean graduated) {
}
