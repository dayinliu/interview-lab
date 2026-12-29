package com.interviewlab.exam.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 试卷实体（04 §3.4 v2_exam.exam_paper DDL 映射）。
 *
 * <p>mode：RANDOM 随机 / CUSTOM 按配置；config JSON 形如
 * {@code {"durationMin":60,"items":[{"categoryId":3,"difficulty":2,"count":10}]}}；
 * position_code 为冗余岗位 code（05 E1 直接返回，免 Feign 反查）。</p>
 */
@TableName("exam_paper")
public class ExamPaper {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 岗位 id（逻辑引用 v2_bank.position.id）。 */
    private Long positionId;

    /** 冗余岗位 code。 */
    private String positionCode;

    private String name;

    /** RANDOM 随机 / CUSTOM 按配置。 */
    private String mode;

    /** 组卷配置 JSON（E10 请求 config 的落库形态）。 */
    private String config;

    private Integer totalCount;

    private Integer durationMin;

    /** 1 上架 0 下架。 */
    private Integer status;

    private Long createdBy;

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

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getConfig() {
        return config;
    }

    public void setConfig(String config) {
        this.config = config;
    }

    public Integer getTotalCount() {
        return totalCount;
    }

    public void setTotalCount(Integer totalCount) {
        this.totalCount = totalCount;
    }

    public Integer getDurationMin() {
        return durationMin;
    }

    public void setDurationMin(Integer durationMin) {
        this.durationMin = durationMin;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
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
