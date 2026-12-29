package com.interviewlab.exam.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * E3 考试详情（{@code {attempt:{id,status,score,durationMin,startAt,submitAt},questions:[...]}}）。
 * 非本人访问 → 404 E3101（防枚举，05 §1）。
 */
public record AttemptDetailVO(AttemptInfo attempt, List<AnswerItem> questions) {

    /** 考试信息（durationMin 为试卷时长配置；score 未交卷为 null）。 */
    public record AttemptInfo(Long id, String status, BigDecimal score, Integer durationMin,
                              @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime startAt,
                              @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime submitAt) {
    }

    /** 答题项（content/selfRating 实时态）。 */
    public record AnswerItem(Long questionId, String title, Integer difficulty, String content,
                             Integer selfRating) {
    }
}
