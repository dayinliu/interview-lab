package com.interviewlab.bank.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 题目分类实体（04 §3.2 v2_bank.category：岗位下平铺）。
 * uk_position_slug（岗位内 slug 唯一，导入按「岗位+slug」定位）+ uk_position_name（岗位内名唯一）。
 */
@TableName("category")
public class Category {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 逻辑引用 position.id。 */
    private Long positionId;

    private String name;

    /** URL 别名（07 导入 categorySlug）。 */
    private String slug;

    private String icon;

    private String description;

    /** 分类配额（07 §4）。 */
    private Integer questionTarget;

    private Integer sortOrder;

    /** 1 上架 0 下架。 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getPositionId() {
        return positionId;
    }

    public void setPositionId(Long positionId) {
        this.positionId = positionId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Integer getQuestionTarget() {
        return questionTarget;
    }

    public void setQuestionTarget(Integer questionTarget) {
        this.questionTarget = questionTarget;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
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
