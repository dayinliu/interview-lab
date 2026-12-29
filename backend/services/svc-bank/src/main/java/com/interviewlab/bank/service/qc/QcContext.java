package com.interviewlab.bank.service.qc;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 机检上下文（由调用方 ImportService/QuestionAdminService 完成数据库侧解析后注入；
 * 规则引擎本体保持纯函数，便于 L1 全量正反例覆盖）。
 *
 * <ul>
 *   <li>structureResolution：R10/R11 的存在性判定结果（岗位/分类/知识点/关联/企业标签）；</li>
 *   <li>highfreqWhitelist：R05 该岗位白名单（07 §4.4，配置注入）；</li>
 *   <li>existingNormalizedTitles：R09 同岗位既有归一化标题集（含批内先到条目）；</li>
 *   <li>existingDeepAnalysis：R12 update 通道原深度解析（insert 通道为 null）。</li>
 * </ul>
 */
public record QcContext(
        String positionCode,
        boolean positionExists,
        Integer positionTarget,
        boolean categoryExists,
        boolean knowledgeExists,
        List<String> missingRelatedSlugs,
        Set<String> missingEnterpriseTags,
        Set<String> highfreqWhitelist,
        Set<String> existingNormalizedTitles,
        String existingDeepAnalysis) {

    /** update 通道判定（R12）：existingDeepAnalysis 非空即视为既有题更新。 */
    public boolean isUpdateChannel() {
        return existingDeepAnalysis != null;
    }

    /** 空上下文工厂（无既有题、结构全通过；L1 单测便利）。 */
    public static QcContext clean(String positionCode, Set<String> whitelist) {
        return new QcContext(positionCode, true, 100, true, true,
                List.of(), Set.of(), whitelist, Set.of(), null);
    }
}
