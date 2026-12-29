package com.interviewlab.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * B25 知识点创建/编辑字段（parentId=0 建根，≤2 级；slug 同岗位唯一）。
 */
public record KnowledgeSaveReq(
        @NotNull(message = "positionId 不能为空") Long positionId,
        @NotNull(message = "categoryId 不能为空") Long categoryId,
        Long parentId,
        @NotBlank(message = "name 不能为空") @Size(max = 50) String name,
        @NotBlank(message = "slug 不能为空")
        @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$", message = "slug 须为 kebab-case")
        @Size(max = 50) String slug,
        Integer targetCount,
        Integer sortOrder) {
}
