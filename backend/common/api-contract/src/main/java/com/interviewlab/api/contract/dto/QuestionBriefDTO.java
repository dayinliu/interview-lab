package com.interviewlab.api.contract.dto;

import java.util.List;

public record QuestionBriefDTO(Long id, String title, Integer difficulty, Integer frequency,
                               List<String> tags, List<String> enterpriseTags, String positionCode,
                               String categorySlug, String knowledgeSlug, Integer viewCount) {
}
