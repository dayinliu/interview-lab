package com.interviewlab.exam.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 答题与自评实体（04 §3.4 v2_exam.attempt_answer DDL 映射）。
 *
 * <p>开考（E2）时从 paper_question 复制快照落行——快照隔离：E11 重抽不影响进行中
 * attempt（05 E11 契约）。self_rating：-1 未评 0 不会 1 模糊 2 掌握。
 * uk_attempt_question 唯一。</p>
 */
@TableName("attempt_answer")
public class AttemptAnswer {

    /** 未评分标记（DDL 默认值语义）。 */
    public static final int RATING_UNRATED = -1;

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 考试 id。 */
    private Long attemptId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    private Integer sortOrder;

    /** 题目标题快照。 */
    private String qTitle;

    /** 难度快照。 */
    private Integer qDifficulty;

    /** 分类快照（继承自 paper_question，E8 byCategory 统计）。 */
    private Long categoryId;

    /** 分类名快照。 */
    private String categoryName;

    /** 作答内容（暂存/提交同字段）。 */
    private String content;

    /** -1 未评 0 不会 1 模糊 2 掌握。 */
    private Integer selfRating;

    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getAttemptId() {
        return attemptId;
    }

    public void setAttemptId(Long attemptId) {
        this.attemptId = attemptId;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public void setQuestionId(Long questionId) {
        this.questionId = questionId;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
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

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    public String getCategoryName() {
        return categoryName;
    }

    public void setCategoryName(String categoryName) {
        this.categoryName = categoryName;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Integer getSelfRating() {
        return selfRating;
    }

    public void setSelfRating(Integer selfRating) {
        this.selfRating = selfRating;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
