package com.interviewlab.bank.service;

import java.util.List;

/**
 * 9 维题目条目的内存归一表示（导入条目 / B14 手工建题共用，07 §1 字段权威表）。
 * camelCase 进出（JSON/API）、snake_case 落库由 QuestionAdminService/ImportService 转换。
 *
 * @param line           导入文件内 1-based 行号（手工建题恒 0，仅用于 errors[] 报告）
 * @param position       岗位 code（java/frontend/test/ops）
 * @param categorySlug   分类 slug（文件头/请求传入）
 * @param knowledgeSlug  知识点 slug（可空）
 * @param title          标题（1~200）
 * @param stem           ① 题干（可空=title 即题干）
 * @param quickAnswer    ② 速答（30~200 字）
 * @param deepAnalysis   ③ 深度解析（≥300 字）
 * @param caseStudy      ④ 实战案例（≤1500，可空）
 * @param codeExample    ⑤ 代码示例（条件必填，```lang 围栏）
 * @param pitfalls       ⑥ 常见误区（≤800，可空）
 * @param followUps      ⑦ 追问 1~5 条
 * @param versionDiff    ⑧ 版本差异（≤600，R07 命中必填）
 * @param relatedKnowledge ⑨ 关联知识点 slug（≤5，入库转 related_ids）
 * @param difficulty     1/2/3
 * @param frequency      1/2/3（R05 命中自动降级 2）
 * @param tags           自由标签 ≤5×12
 * @param enterpriseTags 企业标签 ≤4（必须存在于 tag 表，R11）
 */
public record ParsedQuestion(
        int line,
        String position,
        String categorySlug,
        String knowledgeSlug,
        String title,
        String stem,
        String quickAnswer,
        String deepAnalysis,
        String caseStudy,
        String codeExample,
        String pitfalls,
        List<FollowUp> followUps,
        String versionDiff,
        List<String> relatedKnowledge,
        Integer difficulty,
        Integer frequency,
        List<String> tags,
        List<String> enterpriseTags) {

    /** ⑦ 面试官追问条目。 */
    public record FollowUp(String question, String hint) {
    }

    /** 归一化标题（TitleNormalizer 捷径）。 */
    public String normalizedTitle() {
        return TitleNormalizer.normalize(title);
    }
}
