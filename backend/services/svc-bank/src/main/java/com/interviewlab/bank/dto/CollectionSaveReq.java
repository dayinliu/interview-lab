package com.interviewlab.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * B30 题单创建/编辑字段（uk_position_slug；type 首版恒 official）。
 */
public record CollectionSaveReq(
        @NotNull(message = "positionId 不能为空") Long positionId,
        @NotBlank(message = "name 不能为空") @Size(max = 100) String name,
        @NotBlank(message = "slug 不能为空")
        @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$", message = "slug 须为 kebab-case")
        @Size(max = 100) String slug,
        @Size(max = 500) String description,
        Integer sortOrder) {
}
