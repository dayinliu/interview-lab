package com.interviewlab.learning.dto;

/**
 * L6 改学习状态请求（{@code {status:0|1|2}}）。
 * 枚举校验在服务层执行（越界 → L1101 而非通用 G0101，05 §5.4.4 特有码优先）。
 */
public record RecordStatusReq(Integer status) {
}
