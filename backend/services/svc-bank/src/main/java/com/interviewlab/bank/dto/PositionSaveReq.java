package com.interviewlab.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * B23 岗位创建/编辑字段（04 §3.2 position 列口径；code 创建后不变——唯一键与路由锚点）。
 */
public record PositionSaveReq(
        @NotBlank(message = "code 不能为空") @Size(max = 20, message = "code 最长 20") String code,
        @NotBlank(message = "name 不能为空") @Size(max = 50, message = "name 最长 50") String name,
        @Size(max = 50) String icon,
        @Size(max = 200) String description,
        Integer questionTarget,
        Integer sortOrder) {
}
