package com.interviewlab.bank.dto;

import java.util.List;

/**
 * 题目列表项（05 B4/B6/B7/B9/B11：{id,title,difficulty,frequency,tags[],enterpriseTags[],
 * positionCode,categorySlug,knowledgeSlug,viewCount}）——匿名/登录同构，均无答案字段。
 */
public record QuestionBriefVO(Long id, String title, Integer difficulty, Integer frequency,
                              List<String> tags, List<String> enterpriseTags,
                              String positionCode, String categorySlug, String knowledgeSlug,
                              Integer viewCount) {
}
