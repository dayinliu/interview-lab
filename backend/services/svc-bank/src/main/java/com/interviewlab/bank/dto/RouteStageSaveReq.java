package com.interviewlab.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * B28 阶段创建/编辑字段。
 */
public record RouteStageSaveReq(
        @NotBlank(message = "name 不能为空") @Size(max = 100) String name,
        @Size(max = 500) String description,
        @Size(max = 200) String goal,
        Integer sortOrder) {
}
