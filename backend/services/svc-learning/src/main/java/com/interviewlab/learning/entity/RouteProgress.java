package com.interviewlab.learning.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 学习路线进度实体（04 §3.3 v2_learn.route_progress DDL 映射）。
 *
 * <p>uk_user_question：题目在任意路线只记一次进度——同一题经不同路线标记 done
 * → 404 B3103（题目不属于该路线，R2 契约语义）。</p>
 *
 * <p>stage_id：R2 经 bank routesBatch 结构校验题目归属后落<b>真实阶段 id</b>
 * （2026-12-29 契约增补）；历史缺口期遗留的 stage_id=0 占位行在 R1 读侧按
 * questionId 归属到结构阶段兼容（见 RouteProgressService）。</p>
 */
@TableName("route_progress")
public class RouteProgress {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 路线 id（逻辑引用 v2_bank.route.id）。 */
    private Long routeId;

    /** 阶段 id（逻辑引用 v2_bank.route_stage.id；0=结构源缺失占位）。 */
    private Long stageId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    /** 0 未完成 1 已完成。 */
    private Integer done;

    private LocalDateTime doneAt;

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

    public Long getRouteId() {
        return routeId;
    }

    public void setRouteId(Long routeId) {
        this.routeId = routeId;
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

    public Integer getDone() {
        return done;
    }

    public void setDone(Integer done) {
        this.done = done;
    }

    public LocalDateTime getDoneAt() {
        return doneAt;
    }

    public void setDoneAt(LocalDateTime doneAt) {
        this.doneAt = doneAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
