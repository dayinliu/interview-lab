package com.interviewlab.bank.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * B21 质检问题项（05 §5.4.2：{id,questionId,ruleCode,severity,detail,status,createdAt}）。
 * detail 为 JSON 文本（04 qc_issue.detail JSON 列原样出参）。
 */
public record QcIssueVO(Long id, Long questionId, String ruleCode, Integer severity, String detail,
                        Integer status,
                        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt) {
}
