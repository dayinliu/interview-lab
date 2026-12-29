package com.interviewlab.learning.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * L14 今日复习队列（{@code {dueCount,items:[{questionId,title,difficulty,stage,lastReviewedAt}]}}）。
 * items ≤50（05 §5.4.4）；dueCount 为到期总数（可能大于 items 截断数）。
 */
public record ReviewTodayVO(long dueCount, List<Item> items) {

    /** 队列项。 */
    public record Item(Long questionId, String title, Integer difficulty, Integer stage,
                       @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime lastReviewedAt) {
    }
}
