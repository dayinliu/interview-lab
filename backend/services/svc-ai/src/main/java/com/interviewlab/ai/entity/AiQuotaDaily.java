package com.interviewlab.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * AI 配额日切对账实体（04 §3.5 v2_ai.ai_quota_daily，uk_user_date）。
 *
 * <p>Redis 计数为热路径（05 I2 读数、A5101 判定），本表在每次配额消耗后
 * upsert 当日快照：used 累加 + limit 写入当日生效值——管理端改配置不影响
 * 已发额度（limit 快照语义）。Redis 键丢失（LRU 逐出/重启）时，
 * 当日行作为恢复数据源重建计数。</p>
 */
@TableName("ai_quota_daily")
public class AiQuotaDaily {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private LocalDate quotaDate;

    private Integer chatUsed;

    /** 写入当日生效值（快照）。 */
    private Integer chatLimit;

    private Integer interviewUsed;

    /** 写入当日生效值（快照）。 */
    private Integer interviewLimit;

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

    public LocalDate getQuotaDate() {
        return quotaDate;
    }

    public void setQuotaDate(LocalDate quotaDate) {
        this.quotaDate = quotaDate;
    }

    public Integer getChatUsed() {
        return chatUsed;
    }

    public void setChatUsed(Integer chatUsed) {
        this.chatUsed = chatUsed;
    }

    public Integer getChatLimit() {
        return chatLimit;
    }

    public void setChatLimit(Integer chatLimit) {
        this.chatLimit = chatLimit;
    }

    public Integer getInterviewUsed() {
        return interviewUsed;
    }

    public void setInterviewUsed(Integer interviewUsed) {
        this.interviewUsed = interviewUsed;
    }

    public Integer getInterviewLimit() {
        return interviewLimit;
    }

    public void setInterviewLimit(Integer interviewLimit) {
        this.interviewLimit = interviewLimit;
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
