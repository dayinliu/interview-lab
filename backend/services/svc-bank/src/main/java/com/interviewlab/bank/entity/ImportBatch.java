package com.interviewlab.bank.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 批量导入批次实体（04 §3.2 v2_bank.import_batch）。
 *
 * <ul>
 *   <li>update_count = biz_key 命中的更新数（增量更新能力，修复 1.0 D4）；</li>
 *   <li>dry_run：1=演练不入库（仅落本条审计行，07 §3.4）；</li>
 *   <li>status：0 处理中 1 完成 2 失败（0 存在时新导入 → B4102）；</li>
 *   <li>error_report：条目级错误 JSON [{line,code,message}]（与 05 B20 出参一致）。</li>
 * </ul>
 */
@TableName("import_batch")
public class ImportBatch {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String fileName;

    /** 批次展示用（不用于去重，07 §2.1）。 */
    private String fileMd5;

    /** 导入文件声明的岗位（与条目 position 校验一致）。 */
    private String positionCode;

    private Integer totalCount;

    private Integer insertCount;

    private Integer updateCount;

    private Integer skipCount;

    private Integer errorCount;

    /** 1=演练不入库。 */
    private Integer dryRun;

    /** 0 处理中 1 完成 2 失败。 */
    private Integer status;

    /** 条目级错误 JSON [{line,code,message}]。 */
    private String errorReport;

    private Long operatorId;

    private LocalDateTime createdAt;

    private LocalDateTime finishedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getFileMd5() {
        return fileMd5;
    }

    public void setFileMd5(String fileMd5) {
        this.fileMd5 = fileMd5;
    }

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
    }

    public Integer getTotalCount() {
        return totalCount;
    }

    public void setTotalCount(Integer totalCount) {
        this.totalCount = totalCount;
    }

    public Integer getInsertCount() {
        return insertCount;
    }

    public void setInsertCount(Integer insertCount) {
        this.insertCount = insertCount;
    }

    public Integer getUpdateCount() {
        return updateCount;
    }

    public void setUpdateCount(Integer updateCount) {
        this.updateCount = updateCount;
    }

    public Integer getSkipCount() {
        return skipCount;
    }

    public void setSkipCount(Integer skipCount) {
        this.skipCount = skipCount;
    }

    public Integer getErrorCount() {
        return errorCount;
    }

    public void setErrorCount(Integer errorCount) {
        this.errorCount = errorCount;
    }

    public Integer getDryRun() {
        return dryRun;
    }

    public void setDryRun(Integer dryRun) {
        this.dryRun = dryRun;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getErrorReport() {
        return errorReport;
    }

    public void setErrorReport(String errorReport) {
        this.errorReport = errorReport;
    }

    public Long getOperatorId() {
        return operatorId;
    }

    public void setOperatorId(Long operatorId) {
        this.operatorId = operatorId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }
}
