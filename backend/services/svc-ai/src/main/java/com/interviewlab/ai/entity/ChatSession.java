package com.interviewlab.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * AI 会话实体（04 §3.5 v2_ai.chat_session）。
 *
 * <ul>
 *   <li>type：CHAT 助教问答 / INTERVIEW 模拟面试（共管道，I3 type? 筛选）；</li>
 *   <li>status：1 进行中 2 已结束 0 已删除（I6 DELETE 为软删 status=0，幂等）；</li>
 *   <li>question_id：从题目页发起时的溯源（逻辑引用 v2_bank.question.id，04 §4 无快照，
 *       下架后跳转 404 提示）；</li>
 *   <li>position_code：INTERVIEW 场次的岗位（I9 出题与评分的岗位上下文）。</li>
 * </ul>
 */
@TableName("chat_session")
public class ChatSession {

    /** CHAT 助教问答。 */
    public static final String TYPE_CHAT = "CHAT";
    /** INTERVIEW 模拟面试。 */
    public static final String TYPE_INTERVIEW = "INTERVIEW";

    /** status：进行中。 */
    public static final int STATUS_ACTIVE = 1;
    /** status：已结束。 */
    public static final int STATUS_FINISHED = 2;
    /** status：已删除（软删）。 */
    public static final int STATUS_DELETED = 0;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String type;

    private String title;

    private Long questionId;

    private String positionCode;

    /** 1 进行中 2 已结束 0 已删除。 */
    private Integer status;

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

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public void setQuestionId(Long questionId) {
        this.questionId = questionId;
    }

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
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
