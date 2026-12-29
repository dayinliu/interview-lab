package com.interviewlab.bank.dto;

import java.util.List;

/**
 * B5 题目详情（登录档）：Brief 全字段 + 9 维内容（05 §5.4.2）。
 * 不含个人学习态（02 §8 无环原则——详情页由前端并行请求本接口与 svc-learning L20）。
 */
public record QuestionDetailVO(Long id, String title, Integer difficulty, Integer frequency,
                               List<String> tags, List<String> enterpriseTags,
                               String positionCode, String categorySlug, String knowledgeSlug,
                               Integer viewCount,
                               String stem, String quickAnswer, String deepAnalysis,
                               String caseStudy, String codeExample, String pitfalls,
                               List<FollowUpVO> followUps, String versionDiff,
                               List<RelatedVO> related, Long categoryId) {
}
