package com.interviewlab.bank.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * B14/B15 手工建题/编辑请求（05：9 维 + 元数据，04 §5 字段口径）。
 * 长度/内容规范由机检管线校验（B1103 带规则号），此处仅做结构级约束。
 */
public record QuestionSaveReq(
        @NotBlank(message = "position 不能为空") String position,
        @NotBlank(message = "categorySlug 不能为空") String categorySlug,
        String knowledgeSlug,
        @NotBlank(message = "title 不能为空") String title,
        String stem,
        @NotBlank(message = "quickAnswer 不能为空") String quickAnswer,
        @NotBlank(message = "deepAnalysis 不能为空") String deepAnalysis,
        String caseStudy,
        String codeExample,
        String pitfalls,
        List<FollowUpVO> followUps,
        String versionDiff,
        List<String> relatedKnowledge,
        @NotNull(message = "difficulty 不能为空") @Min(1) @Max(3) Integer difficulty,
        @NotNull(message = "frequency 不能为空") @Min(1) @Max(3) Integer frequency,
        List<String> tags,
        List<String> enterpriseTags,
        Integer sortOrder) {
}
