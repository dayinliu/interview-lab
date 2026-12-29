package com.interviewlab.learning.dto;

/**
 * L15 复习评分请求（{@code {rating:0|1|2}}）。
 * 枚举校验在服务层执行（越界 → L1102 复习评分参数不合法）。
 */
public record GradeReq(Integer rating) {
}
