package com.interviewlab.ai.dto;

/** I1 当前模型视图：{model, configured}（configured=已注入上游 Key 且功能开启）。 */
public record ModelVO(String model, boolean configured) {
}
