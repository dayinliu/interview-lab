package com.interviewlab.learning.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 学习进度实体（04 §3.3 v2_learn.learn_record DDL 映射）。
 *
 * <p>status：0 未学 / 1 已掌握(已学) / 2 待复习。read_count 仅由 L7
 * {@code POST /records/{id}/read} 递增——L6 改状态绝不触碰（D1 修复）。
 * 错题移出 markLearned=true 时 status=1 + learned_at（D3 修复，同事务）。</p>
 */
@TableName("learn_record")
public class LearnRecord {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    /** 题目标题快照。 */
    private String qTitle;

    /** 难度快照。 */
    private Integer qDifficulty;

    /** 岗位代码快照。 */
    private String positionCode;

    /** 0 未学 1 已掌握 2 待复习。 */
    private Integer status;

    /** 阅读次数（唯一递增入口 L7）。 */
    private Integer readCount;

    private LocalDateTime lastReadAt;

    /** 标记已学时间。 */
    private LocalDateTime learnedAt;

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

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getReadCount() {
        return readCount;
    }

    public void setReadCount(Integer readCount) {
        this.readCount = readCount;
    }

    public LocalDateTime getLastReadAt() {
        return lastReadAt;
    }

    public void setLastReadAt(LocalDateTime lastReadAt) {
        this.lastReadAt = lastReadAt;
    }

    public LocalDateTime getLearnedAt() {
        return learnedAt;
    }

    public void setLearnedAt(LocalDateTime learnedAt) {
        this.learnedAt = learnedAt;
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
