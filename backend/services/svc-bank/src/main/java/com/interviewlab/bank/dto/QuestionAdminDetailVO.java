package com.interviewlab.bank.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * B13 管理端题目编辑视图（全字段，含草稿；relatedKnowledge 以 slug 回显便于编辑）。
 */
public record QuestionAdminDetailVO(
        Long id, String positionCode, String categorySlug, String knowledgeSlug,
        String title, String stem, String quickAnswer, String deepAnalysis,
        String caseStudy, String codeExample, String pitfalls,
        List<FollowUpVO> followUps, String versionDiff,
        List<String> relatedKnowledge,
        Integer difficulty, Integer frequency, List<String> tags, List<String> enterpriseTags,
        Integer qcStatus, Integer qualityScore, Integer status, Integer viewCount, Integer sortOrder,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime updatedAt) {
}
