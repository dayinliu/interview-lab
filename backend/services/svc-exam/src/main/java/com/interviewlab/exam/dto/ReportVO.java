package com.interviewlab.exam.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * E8 考试报告（{@code {score,byCategory:[{categoryId,categoryName,rate}],items:[{questionId,title,selfRating}]}}）。
 * rate 为分类得分率 0~100（1 位小数，未评分按 0 计入）；ONGOING 场次返回临时报告。
 */
public record ReportVO(BigDecimal score, List<CategoryRate> byCategory, List<ReportItem> items) {

    /** 分类得分率项。 */
    public record CategoryRate(Long categoryId, String categoryName, Double rate) {
    }

    /** 报告明细项。 */
    public record ReportItem(Long questionId, String title, Integer selfRating) {
    }
}
