package com.interviewlab.learning.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * L12 保存笔记请求（{@code {content}}，≤5000 字——超限走通用 G0101 参数校验）。
 */
public record NoteSaveReq(@NotBlank @Size(max = 5000) String content) {
}
