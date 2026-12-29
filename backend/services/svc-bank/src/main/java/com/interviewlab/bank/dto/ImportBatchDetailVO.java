package com.interviewlab.bank.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * B20 批次详情（B19 全字段 + errorReport:[{line,code,message}]）。
 */
public record ImportBatchDetailVO(Long id, String fileName, String positionCode,
                                  int totalCount, int insertCount, int updateCount, int skipCount, int errorCount,
                                  boolean dryRun, Integer status,
                                  @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt,
                                  List<ImportErrorItem> errorReport) {
}
