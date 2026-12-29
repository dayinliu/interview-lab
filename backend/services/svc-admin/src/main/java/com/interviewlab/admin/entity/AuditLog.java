package com.interviewlab.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 管理操作审计实体（04 §3.6 v2_ops.audit_log）。
 *
 * <p>O7 异步归口入库（02 §6 审计最终一致，失败不重试）；actor_id/actor_name
 * 由 detail JSON 中的 {@code actorId/actorName} 提取落列（O7 DTO 无 actor 字段，
 * 05 §5.4.7——O4 actorId 筛选与 actorName 展示依赖该提取），detail 原文保留。</p>
 */
@TableName("audit_log")
public class AuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long actorId;

    private String actorName;

    /** 来源服务 svc-user/svc-bank/...。 */
    private String service;

    /** 动作 QUESTION_CREATE/IMPORT_RUN/QC_HANDLE/QUOTA_CONFIG_UPDATE/...。 */
    private String action;

    private String targetType;

    private String targetId;

    /** 上下文 JSON（含 actorId/actorName 与动作明细）。 */
    private String detail;

    private String ip;

    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getActorId() {
        return actorId;
    }

    public void setActorId(Long actorId) {
        this.actorId = actorId;
    }

    public String getActorName() {
        return actorName;
    }

    public void setActorName(String actorName) {
        this.actorName = actorName;
    }

    public String getService() {
        return service;
    }

    public void setService(String service) {
        this.service = service;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getTargetType() {
        return targetType;
    }

    public void setTargetType(String targetType) {
        this.targetType = targetType;
    }

    public String getTargetId() {
        return targetId;
    }

    public void setTargetId(String targetId) {
        this.targetId = targetId;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public String getIp() {
        return ip;
    }

    public void setIp(String ip) {
        this.ip = ip;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
