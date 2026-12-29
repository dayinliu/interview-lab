package com.interviewlab.exam.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 考试记录实体（04 §3.4 v2_exam.exam_attempt DDL 映射）。
 *
 * <p>status：ONGOING/SUBMITTED/ABANDONED；score 自评加权百分制
 * （score=Σ(10×{0:0,1:0.6,2:1})/题数×10，1 位小数）；paper_name 快照。
 * E4101/E4102 冲突控制见 05 §5.4.5（AttemptService）。</p>
 */
@TableName("exam_attempt")
public class ExamAttempt {

    public static final String STATUS_ONGOING = "ONGOING";
    public static final String STATUS_SUBMITTED = "SUBMITTED";
    public static final String STATUS_ABANDONED = "ABANDONED";

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long paperId;

    /** 试卷名快照。 */
    private String paperName;

    private Long userId;

    /** ONGOING/SUBMITTED/ABANDONED。 */
    private String status;

    /** 自评加权百分制（1 位小数；未交卷为 null）。 */
    private BigDecimal score;

    /** 实际用时秒（交卷时计算）。 */
    private Integer durationSec;

    private Integer questionCount;

    private LocalDateTime startAt;

    private LocalDateTime submitAt;

    private LocalDateTime createdAt;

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

    public String getPaperName() {
        return paperName;
    }

    public void setPaperName(String paperName) {
        this.paperName = paperName;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public BigDecimal getScore() {
        return score;
    }

    public void setScore(BigDecimal score) {
        this.score = score;
    }

    public Integer getDurationSec() {
        return durationSec;
    }

    public void setDurationSec(Integer durationSec) {
        this.durationSec = durationSec;
    }

    public Integer getQuestionCount() {
        return questionCount;
    }

    public void setQuestionCount(Integer questionCount) {
        this.questionCount = questionCount;
    }

    public LocalDateTime getStartAt() {
        return startAt;
    }

    public void setStartAt(LocalDateTime startAt) {
        this.startAt = startAt;
    }

    public LocalDateTime getSubmitAt() {
        return submitAt;
    }

    public void setSubmitAt(LocalDateTime submitAt) {
        this.submitAt = submitAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
