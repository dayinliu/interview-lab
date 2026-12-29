package com.interviewlab.bank.dto;

/**
 * 导入条目级错误（05 B18/B20 errors[]：{line,code,message}；line=questions 数组 1-based 序号，
 * 文件级错误 line=0；code ∈ B1101/B1103/B3102/B4101/G0102，B1103 message 带 [Rxx] 规则号前缀）。
 */
public record ImportErrorItem(int line, String code, String message) {
}
