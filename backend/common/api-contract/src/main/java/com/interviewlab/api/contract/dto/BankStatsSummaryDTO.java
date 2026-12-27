package com.interviewlab.api.contract.dto;

import java.util.Map;

/** B33 题库统计汇总。 */
public record BankStatsSummaryDTO(long questionTotal, Map<String, Long> byPosition, long pendingQc,
                                  long blockingQc, long draftCount, long todayImported) {
}
