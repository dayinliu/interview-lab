package com.interviewlab.exam.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * E5 自评请求（{@code {selfRating:0|1|2}}；越界 G0101，契约特有码标注）。
 */
public record RatingReq(@NotNull @Min(0) @Max(2) Integer selfRating) {
}
