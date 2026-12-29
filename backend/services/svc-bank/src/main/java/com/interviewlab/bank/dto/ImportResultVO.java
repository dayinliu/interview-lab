package com.interviewlab.bank.dto;

import java.util.List;

/**
 * B18 导入响应（05 §5.4.2：
 * {batchId,fileCount,inserted,updated,skipped,errors:[{line,code,message}]}）。
 */
public record ImportResultVO(Long batchId, int fileCount, int inserted, int updated, int skipped,
                             List<ImportErrorItem> errors) {
}
