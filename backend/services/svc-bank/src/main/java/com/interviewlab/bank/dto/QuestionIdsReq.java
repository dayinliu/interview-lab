package com.interviewlab.bank.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * B29/B30 题目批量追加请求：{questionIds:[…]}（非空，≤200/次）。
 */
public record QuestionIdsReq(@NotEmpty(message = "questionIds 不能为空") List<Long> questionIds) {
}
