package com.interviewlab.bank.dto;

/**
 * B22 质检处理请求：{status:1|2}（1 已修复 2 已忽略；处理完成触发 quality_score 重算）。
 */
public record QcHandleReq(Integer status) {
}
