package com.interviewlab.bank.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 阶段题目序列实体（04 §3.2 v2_bank.route_stage_item，uk_stage_question 防重复）。
 */
@TableName("route_stage_item")
public class RouteStageItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 逻辑引用 route_stage.id。 */
    private Long stageId;

    /** 逻辑引用 question.id。 */
    private Long questionId;

    private Integer sortOrder;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getStageId() {
        return stageId;
    }

    public void setStageId(Long stageId) {
        this.stageId = stageId;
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
}
