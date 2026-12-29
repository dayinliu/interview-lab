package com.interviewlab.bank.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * B19/B20 导入批次视图（05 §5.4.2：
 * {id,fileName,positionCode,totalCount,insertCount,updateCount,skipCount,errorCount,dryRun,status,createdAt}）。
 */
public record ImportBatchVO(Long id, String fileName, String positionCode,
                            int totalCount, int insertCount, int updateCount, int skipCount, int errorCount,
                            boolean dryRun, Integer status,
                            @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt) {
}
