package com.interviewlab.bank.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 岗位实体（04 §3.2 v2_bank.position DDL 的 camelCase 映射）。
 *
 * <p>岗位是数据不是代码（01 §2）：新增岗位 = position 插入一条记录 + 知识树配额，
 * 不新增服务、不改表结构。code 唯一（uk_code），API 按岗位代码路由筛选（05 B1/B2）。</p>
 */
@TableName("position")
public class Position {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 岗位代码 java/frontend/test/ops（uk_code 唯一）。 */
    private String code;

    private String name;

    private String icon;

    private String description;

    /** 题量配额（07 §4 知识树配额的岗位汇总）。 */
    private Integer questionTarget;

    private Integer sortOrder;

    /** 1 上架 0 隐藏（test/ops 预留=上架但灰态）。 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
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
