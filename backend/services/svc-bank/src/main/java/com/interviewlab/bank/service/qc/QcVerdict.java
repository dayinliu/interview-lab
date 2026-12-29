package com.interviewlab.bank.service.qc;

import java.util.List;

/**
 * 机检结论（07 §5 语义：阻断=拒绝该条导入 errors[] 记一条；警告=入库 + qc_issue）。
 *
 * @param blockings          阻断项（首个命中即短路；errorCode ∈ B1101/B1103/B3102，message 带 [Rxx] 前缀）
 * @param warnings           警告项（入库后落 qc_issue，ruleCode=Rxx，detail 为 JSON 上下文）
 * @param effectiveFrequency R05 命中自动降级后的频度（未降级与入参一致）
 */
public record QcVerdict(List<Blocking> blockings, List<Warning> warnings, int effectiveFrequency) {

    /** 阻断项：errorCode 为 errors[] 明细码（B1101/B1103/B3102/G0102 值域，05 §7 §3.4）。 */
    public record Blocking(String errorCode, String message) {
    }

    /** 警告项：落 qc_issue(rule_code, severity=2, detail)。 */
    public record Warning(String ruleCode, String detailJson) {
    }

    public boolean blocked() {
        return blockings != null && !blockings.isEmpty();
    }
}
