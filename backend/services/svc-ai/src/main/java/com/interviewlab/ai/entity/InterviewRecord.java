package com.interviewlab.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 模拟面试报告实体（04 §3.5 v2_ai.interview_record，uk_session 一场一会话）。
 *
 * <p>I12 报告状态由 scores 是否落库<b>派生</b>（DDL 无 status 列）：
 * scores=NULL → SCORING（评分异步进行中）；scores 非 NULL → DONE。
 * 评分经上游模型产出 JSON；上游不可用时降级为本地启发式评估（summary 中显式标注）。</p>
 */
@TableName("interview_record")
public class InterviewRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    private Long userId;

    private String positionCode;

    /** 1 简单 2 中等 3 困难。 */
    private Integer difficulty;

    /** 计划轮数（一场面试一次配额在 start 时消耗）。 */
    private Integer rounds;

    /** 出题大纲 JSON [{"round":1,"topic":"线程池","angle":"参数与执行流程"}]。 */
    private String plan;

    /** 评分 JSON {"dimensions":[{"name","score","comment"}],"overall"}。 */
    private String scores;

    /** 综合评语与改进建议。 */
    private String summary;

    private LocalDateTime finishedAt;

    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public void setSessionId(Long sessionId) {
        this.sessionId = sessionId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
    }

    public Integer getDifficulty() {
        return difficulty;
    }

    public void setDifficulty(Integer difficulty) {
        this.difficulty = difficulty;
    }

    public Integer getRounds() {
        return rounds;
    }

    public void setRounds(Integer rounds) {
        this.rounds = rounds;
    }

    public String getPlan() {
        return plan;
    }

    public void setPlan(String plan) {
        this.plan = plan;
    }

    public String getScores() {
        return scores;
    }

    public void setScores(String scores) {
        this.scores = scores;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
