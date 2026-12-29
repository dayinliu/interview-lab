package com.interviewlab.learning.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 收藏实体（04 §3.3 v2_learn.favorite DDL 映射）。
 *
 * <p>uk_user_question 唯一（重复收藏 → L4101）；q_title/q_difficulty/position_code
 * 为写入时点 bank 快照（04 §4：写路径 Feign 校验后同事务落快照，只读不回同步）。</p>
 */
@TableName("favorite")
public class Favorite {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户 id（逻辑引用 v2_user.sys_user.id）。 */
    private Long userId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    /** 题目标题快照。 */
    private String qTitle;

    /** 难度快照（1 简单 2 中等 3 困难）。 */
    private Integer qDifficulty;

    /** 岗位代码快照。 */
    private String positionCode;

    private LocalDateTime createdAt;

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

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
