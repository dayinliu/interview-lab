package com.interviewlab.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * B24 分类创建/编辑字段（uk_position_slug：岗位内 slug 唯一，kebab-case）。
 */
public record CategorySaveReq(
        @NotNull(message = "positionId 不能为空") Long positionId,
        @NotBlank(message = "name 不能为空") @Size(max = 50) String name,
        @NotBlank(message = "slug 不能为空")
        @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$", message = "slug 须为 kebab-case")
        @Size(max = 50) String slug,
        @Size(max = 50) String icon,
        @Size(max = 200) String description,
        Integer questionTarget,
        Integer sortOrder) {
}
