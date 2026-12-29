package com.interviewlab.learning.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 错题本实体（04 §3.3 v2_learn.wrong_book DDL 映射）。
 *
 * <p>resolved：0 未解决 1 已解决。L10 markLearned=true → 同事务 resolved=1 +
 * learn_record.status=1/learned_at（D3 修复）；false → 本行物理删除（仅移出）。</p>
 */
@TableName("wrong_book")
public class WrongBook {

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 题目 id（逻辑引用 v2_bank.question.id）。 */
    private Long questionId;

    /** 题目标题快照。 */
    private String qTitle;

    /** 难度快照。 */
    private Integer qDifficulty;

    /** 岗位代码快照。 */
    private String positionCode;

    /** 累计加错次数（重复加错累加）。 */
    private Integer wrongCount;

    /** 0 未解决 1 已解决。 */
    private Integer resolved;

    /** 最近一次加错时间。 */
    private LocalDateTime wrongAt;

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

    public Integer getQDifficulty() {
        return qDifficulty;
    }

    public void setQDifficulty(Integer qDifficulty) {
        this.qDifficulty = qDifficulty;
    }

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
    }

    public Integer getWrongCount() {
        return wrongCount;
    }

    public void setWrongCount(Integer wrongCount) {
        this.wrongCount = wrongCount;
    }

    public Integer getResolved() {
        return resolved;
    }

    public void setResolved(Integer resolved) {
        this.resolved = resolved;
    }

    public LocalDateTime getWrongAt() {
        return wrongAt;
    }

    public void setWrongAt(LocalDateTime wrongAt) {
        this.wrongAt = wrongAt;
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
