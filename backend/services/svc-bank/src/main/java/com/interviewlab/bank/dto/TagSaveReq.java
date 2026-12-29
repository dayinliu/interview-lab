package com.interviewlab.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * B26 标签创建/编辑字段（uk_position_type_name；type=enterprise 企业高频 / topic 主题）。
 */
public record TagSaveReq(
        @NotNull(message = "positionId 不能为空") Long positionId,
        @NotBlank(message = "name 不能为空") @Size(max = 50) String name,
        @Pattern(regexp = "enterprise|topic", message = "type 须为 enterprise/topic") String type,
        Integer sortOrder) {
}
