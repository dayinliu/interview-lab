package com.interviewlab.learning.dto;

import java.util.List;

/**
 * L1 学习状态联合列表项（{@code QuestionBriefVO+learnStatus}，05 §5.4.4）。
 *
 * <p><b>完整字段（契约增补 questionBriefs 后，2026-12-29）</b>：字段与 bank B4
 * {@code QuestionBriefVO}（id/title/difficulty/frequency/tags/enterpriseTags/
 * positionCode/categorySlug/knowledgeSlug/viewCount）一一对应 + learnStatus
 * （unlearned/learned/reviewing）。数据源：bank 上架题简要分页（questionBriefs）
 * ∪ 本地 learn_record 过滤（无记录的题计入 unlearned）；题目已下架且仅存在于
 * 历史记录时，以本地快照字段（title/difficulty/positionCode）降级渲染，
 * 其余简要字段为 null（如实降级，不伪造）。</p>
 */
public record QuestionLearnVO(Long id, String title, Integer difficulty, Integer frequency,
                              List<String> tags, List<String> enterpriseTags, String positionCode,
                              String categorySlug, String knowledgeSlug, Integer viewCount,
                              String learnStatus) {
}
