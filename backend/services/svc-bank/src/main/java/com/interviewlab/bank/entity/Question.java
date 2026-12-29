package com.interviewlab.bank.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 题目实体（04 §3.2 v2_bank.question，9 维结构，字段定义权威=04 §5）。
 *
 * <ul>
 *   <li>biz_key = sha256(positionCode:categorySlug:normalizedTitle)，uk_biz_key 唯一
 *       （增量导入 upsert 权威键，修复 1.0 D4，07 §3）；</li>
 *   <li>follow_ups / related_ids 为 JSON 文本列，实体以字符串承载，序列化在服务层；</li>
 *   <li>status：2 草稿 1 上架 0 下架；qc_status：0 待检 1 通过 2 有问题；</li>
 *   <li>difficulty：1 简单 2 中等 3 困难；frequency：1 高频 2 常考 3 拓展（R05 白名单约束）。</li>
 * </ul>
 */
@TableName("question")
public class Question {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 逻辑引用 position.id（冗余自 category，岗位级筛选免 JOIN）。 */
    private Long positionId;

    /** 逻辑引用 category.id。 */
    private Long categoryId;

    /** 逻辑引用 knowledge_node.id（可空）。 */
    private Long knowledgeId;

    /** 标题（标准问法）。 */
    private String title;

    /** 唯一业务键 sha256（CHAR(64) 小写十六进制）。 */
    private String bizKey;

    /** ① 面试题干 Markdown。 */
    private String stem;

    /** ② 面试速答（≤200 字）。 */
    private String quickAnswer;

    /** ③ 深度解析。 */
    private String deepAnalysis;

    /** ④ 实战案例。 */
    private String caseStudy;

    /** ⑤ 代码示例 Markdown。 */
    private String codeExample;

    /** ⑥ 常见误区。 */
    private String pitfalls;

    /** ⑦ 面试官追问 JSON [{"question","hint"}]。 */
    private String followUps;

    /** ⑧ 版本差异。 */
    private String versionDiff;

    /** ⑨ 关联知识 knowledge_node.id JSON 数组（展示时解析为名称）。 */
    private String relatedIds;

    /** 1 简单 2 中等 3 困难。 */
    private Integer difficulty;

    /** 1 高频 2 常考 3 拓展（高频准入受 07 R05 白名单约束）。 */
    private Integer frequency;

    /** 自由标签逗号分隔（企业标签走 question_tag）。 */
    private String tags;

    /** 质检分 0~100（07 §5）。 */
    private Integer qualityScore;

    /** 0 待检 1 通过 2 有问题。 */
    private Integer qcStatus;

    /** 2 草稿 1 上架 0 下架。 */
    private Integer status;

    private Integer viewCount;

    private Integer sortOrder;

    /** 逻辑引用 v2_user.sys_user.id。 */
    private Long createdBy;

    private Long updatedBy;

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

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    public Long getKnowledgeId() {
        return knowledgeId;
    }

    public void setKnowledgeId(Long knowledgeId) {
        this.knowledgeId = knowledgeId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getBizKey() {
        return bizKey;
    }

    public void setBizKey(String bizKey) {
        this.bizKey = bizKey;
    }

    public String getStem() {
        return stem;
    }

    public void setStem(String stem) {
        this.stem = stem;
    }

    public String getQuickAnswer() {
        return quickAnswer;
    }

    public void setQuickAnswer(String quickAnswer) {
        this.quickAnswer = quickAnswer;
    }

    public String getDeepAnalysis() {
        return deepAnalysis;
    }

    public void setDeepAnalysis(String deepAnalysis) {
        this.deepAnalysis = deepAnalysis;
    }

    public String getCaseStudy() {
        return caseStudy;
    }

    public void setCaseStudy(String caseStudy) {
        this.caseStudy = caseStudy;
    }

    public String getCodeExample() {
        return codeExample;
    }

    public void setCodeExample(String codeExample) {
        this.codeExample = codeExample;
    }

    public String getPitfalls() {
        return pitfalls;
    }

    public void setPitfalls(String pitfalls) {
        this.pitfalls = pitfalls;
    }

    public String getFollowUps() {
        return followUps;
    }

    public void setFollowUps(String followUps) {
        this.followUps = followUps;
    }

    public String getVersionDiff() {
        return versionDiff;
    }

    public void setVersionDiff(String versionDiff) {
        this.versionDiff = versionDiff;
    }

    public String getRelatedIds() {
        return relatedIds;
    }

    public void setRelatedIds(String relatedIds) {
        this.relatedIds = relatedIds;
    }

    public Integer getDifficulty() {
        return difficulty;
    }

    public void setDifficulty(Integer difficulty) {
        this.difficulty = difficulty;
    }

    public Integer getFrequency() {
        return frequency;
    }

    public void setFrequency(Integer frequency) {
        this.frequency = frequency;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public Integer getQualityScore() {
        return qualityScore;
    }

    public void setQualityScore(Integer qualityScore) {
        this.qualityScore = qualityScore;
    }

    public Integer getQcStatus() {
        return qcStatus;
    }

    public void setQcStatus(Integer qcStatus) {
        this.qcStatus = qcStatus;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getViewCount() {
        return viewCount;
    }

    public void setViewCount(Integer viewCount) {
        this.viewCount = viewCount;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
    }

    public Long getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(Long updatedBy) {
        this.updatedBy = updatedBy;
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
