package com.interviewlab.learning.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * SRS 间隔复习计划实体（04 §3.3 v2_learn.review_plan DDL 映射）。
 *
 * <p>stage 1..7，间隔 1/2/4/7/15/30/60 天（算法实现 {@link com.interviewlab.learning.service.SrsAlgorithm}，
 * 边界单测覆盖 06 §2 必测清单）；status：0 进行中 1 毕业 2 暂停。
 * 今日队列 = status=0 且 next_review_at ≤ 今夜 24:00（L14）。</p>
 */
@TableName("review_plan")
public class ReviewPlan {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    /** 题目标题快照（L14 降级渲染保障）。 */
    private String qTitle;

    /** 难度快照。 */
    private Integer qDifficulty;

    /** 岗位代码快照。 */
    private String positionCode;

    /** SRS 阶段 1..7。 */
    private Integer stage;

    /** 下次复习时间。 */
    private LocalDateTime nextReviewAt;

    private LocalDateTime lastReviewedAt;

    /** 0 进行中 1 毕业 2 暂停。 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public void setQuestionId(Long questionId) {
        this.questionId = questionId;
    }

    public String getQTitle() {
        return qTitle;
    }

    public void setQTitle(String qTitle) {
        this.qTitle = qTitle;
    }

    public Integer getQDifficulty() {
        return qDifficulty;
    }

    public void setQDifficulty(Integer qDifficulty) {
        this.qDifficulty = qDifficulty;
    }

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
    }

    public Integer getStage() {
        return stage;
    }

    public void setStage(Integer stage) {
        this.stage = stage;
    }

    public LocalDateTime getNextReviewAt() {
        return nextReviewAt;
    }

    public void setNextReviewAt(LocalDateTime nextReviewAt) {
        this.nextReviewAt = nextReviewAt;
    }

    public LocalDateTime getLastReviewedAt() {
        return lastReviewedAt;
    }

    public void setLastReviewedAt(LocalDateTime lastReviewedAt) {
        this.lastReviewedAt = lastReviewedAt;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
