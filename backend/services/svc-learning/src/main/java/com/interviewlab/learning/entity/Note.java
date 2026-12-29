package com.interviewlab.learning.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 题目笔记实体（04 §3.3 v2_learn.note DDL 映射）。
 *
 * <p>uk_user_question 每题一篇，L12 upsert；删除物理删（04 §2 用户个人数据策略）。</p>
 */
@TableName("note")
public class Note {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    /** 题目标题快照。 */
    private String qTitle;

    /** 岗位代码快照。 */
    private String positionCode;

    /** 笔记内容（≤5000 字，L12 契约）。 */
    private String content;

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

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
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
