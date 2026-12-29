package com.interviewlab.bank.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * B27 路线创建/编辑字段（uk_position_slug；level 1 入门 2 进阶 3 冲刺）。
 */
public record RouteSaveReq(
        @NotNull(message = "positionId 不能为空") Long positionId,
        @NotBlank(message = "name 不能为空") @Size(max = 100) String name,
        @NotBlank(message = "slug 不能为空")
        @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$", message = "slug 须为 kebab-case")
        @Size(max = 100) String slug,
        @Size(max = 500) String description,
        @Min(1) @Max(3) Integer level,
        Integer estDays,
        @Size(max = 255) String cover,
        Integer sortOrder) {
}
