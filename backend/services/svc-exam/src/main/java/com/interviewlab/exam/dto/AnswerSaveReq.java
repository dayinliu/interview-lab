package com.interviewlab.exam.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * E4 暂存作答请求（{@code {content≤3000字}}；超限走通用 G0101）。
 */
public record AnswerSaveReq(@NotNull @Size(max = 3000) String content) {
}
