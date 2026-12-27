package com.interviewlab.common.web;

/**
 * 参数校验失败明细（G0101 的 data 字段错误数组项，03 §3.1 示例）。
 */
public record FieldErrorItem(String field, String msg) {
}
