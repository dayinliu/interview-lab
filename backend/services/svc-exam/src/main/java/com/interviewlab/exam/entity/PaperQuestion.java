package com.interviewlab.exam.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 试卷题目实体（04 §3.4 v2_exam.paper_question DDL 映射）。
 *
 * <p>组卷时经 Feign B32 校验并落快照（q_title/q_difficulty/category_id/category_name，
 * 04 §4：试卷回放与 E8 分类正确率统计不受 bank 下架影响）。
 * uk_paper_question 唯一。</p>
 */
@TableName("paper_question")
public class PaperQuestion {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 试卷 id。 */
    private Long paperId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    private Integer sortOrder;

    /** 题目标题快照。 */
    private String qTitle;

    /** 难度快照。 */
    private Integer qDifficulty;

    /** 分类快照（E8 byCategory 统计）。 */
    private Long categoryId;

    /** 分类名快照。 */
    private String categoryName;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getPaperId() {
        return paperId;
    }

    public void setPaperId(Long paperId) {
        this.paperId = paperId;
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
}
