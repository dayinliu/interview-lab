package com.interviewlab.learning.dto;

import java.util.List;

/**
 * L16 学习仪表盘（P1 图表唯一数据源，前端不二次计算，05 §5.4.4）。
 *
 * <p>口径（实现内注释同步维护）：</p>
 * <ul>
 *   <li>heatmap：近 90 天每日活跃题数（learn_record 按 COALESCE(last_read_at, learned_at, created_at)
 *       归日去重计数——个人学习热力）；</li>
 *   <li>trend：近 30 天每日 learned（learn_record.learned_at 归日）与 reviews
 *       （review_plan.last_reviewed_at 归日）；</li>
 *   <li>categoryRadar：按 B31 快照 categoryId 聚合，masterRate=该分类 status=1 占比（0~100，
 *       1 位小数）；bank 降级时为空数组（降级渲染）。</li>
 * </ul>
 */
public record DashboardVO(long totalLearned, long reviewingCount, long wrongOpen, long favoriteCount,
                          long noteCount, int streakDays, List<HeatItem> heatmap,
                          List<TrendItem> trend, List<RadarItem> categoryRadar) {

    /** 热力图点（date=yyyy-MM-dd）。 */
    public record HeatItem(String date, long count) {
    }

    /** 趋势点（date=yyyy-MM-dd）。 */
    public record TrendItem(String date, long learned, long reviews) {
    }

    /** 分类掌握度项（masterRate 0~100，1 位小数）。 */
    public record RadarItem(Long categoryId, String categoryName, Double masterRate) {
    }
}
