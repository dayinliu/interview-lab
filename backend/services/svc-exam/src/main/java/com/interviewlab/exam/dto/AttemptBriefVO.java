package com.interviewlab.exam.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * E9 我的考试列表项（{@code AttemptBriefVO{id,paperName,status,score,questionCount,startAt,submitAt}}）。
 */
public record AttemptBriefVO(Long id, String paperName, String status, BigDecimal score,
                             Integer questionCount,
                             @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime startAt,
                             @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime submitAt) {
}
