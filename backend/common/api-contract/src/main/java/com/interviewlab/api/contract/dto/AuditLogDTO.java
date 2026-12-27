package com.interviewlab.api.contract.dto;

/** O7 审计上报条目（异步归口，失败不重试）。 */
public record AuditLogDTO(String service, String action, String targetType, String targetId,
                          String detail, String ip) {
}
