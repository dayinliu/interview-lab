package com.interviewlab.bank.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 质检问题实体（04 §3.2 v2_bank.qc_issue，07 §5 规则号 R01..R14）。
 *
 * <ul>
 *   <li>question_id：条目级问题为 NULL（批次级问题，导入时题目未建）；</li>
 *   <li>severity：1 提示 2 警告 3 阻断（阻断题不入库，库内待处理均为警告/提示级）；</li>
 *   <li>status：0 待处理 1 已修复 2 已忽略（处理完成触发 quality_score 重算）。</li>
 * </ul>
 */
@TableName("qc_issue")
public class QcIssue {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 逻辑引用 question.id（批次级为 NULL）。 */
    private Long questionId;

    /** 逻辑引用 import_batch.id。 */
    private Long batchId;

    /** 07 §5 规则号 R01..R14。 */
    private String ruleCode;

    /** 1 提示 2 警告 3 阻断。 */
    private Integer severity;

    /** 问题上下文 JSON（命中片段/期望值）。 */
    private String detail;

    /** 0 待处理 1 已修复 2 已忽略。 */
    private Integer status;

    private Long handlerId;

    private LocalDateTime handledAt;

    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public void setQuestionId(Long questionId) {
        this.questionId = questionId;
    }

    public Long getBatchId() {
        return batchId;
    }

    public void setBatchId(Long batchId) {
        this.batchId = batchId;
    }

    public String getRuleCode() {
        return ruleCode;
    }

    public void setRuleCode(String ruleCode) {
        this.ruleCode = ruleCode;
    }

    public Integer getSeverity() {
        return severity;
    }

    public void setSeverity(Integer severity) {
        this.severity = severity;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Long getHandlerId() {
        return handlerId;
    }

    public void setHandlerId(Long handlerId) {
        this.handlerId = handlerId;
    }

    public LocalDateTime getHandledAt() {
        return handledAt;
    }

    public void setHandledAt(LocalDateTime handledAt) {
        this.handledAt = handledAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
