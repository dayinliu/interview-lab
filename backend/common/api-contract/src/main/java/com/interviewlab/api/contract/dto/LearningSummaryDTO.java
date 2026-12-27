package com.interviewlab.api.contract.dto;

import java.util.List;

/** L18 用户学习摘要（svc-ai 面试弱项注入，weakCategories ≤3）。 */
public record LearningSummaryDTO(long learnedCount, int streakDays, List<WeakCategoryDTO> weakCategories) {
}
