package com.interviewlab.learning.dto;

import java.util.List;

/**
 * L17 工作台（P0，修复 1.0 D6，05 §5.4.4）。
 *
 * <p>注意契约字段名差异：L16 categoryRadar 项为 {@code categoryName}，
 * L17 weakCategories 项为 {@code name}（05 §5.4.4 原文），故本 VO 持独立
 * {@link WeakCategory} 类型而非复用 RadarItem。</p>
 */
public record WorkbenchVO(ContinueQuestion continueQuestion, TodayReview todayReview,
                          List<WeakCategory> weakCategories,
                          List<FavoriteVO> recentFavorites,
                          List<RouteProgressItem> routeProgress,
                          int streakDays, long totalLearned) {

    /** 继续学习（最近一次阅读且未掌握的题；无则 null）。 */
    public record ContinueQuestion(Long questionId, String title) {
    }

    /** 今日复习到期数。 */
    public record TodayReview(long dueCount) {
    }

    /** 弱项分类项（L17 契约字段名：categoryId/name/masterRate）。 */
    public record WeakCategory(Long categoryId, String name, Double masterRate) {
    }

    /**
     * 路线进度项（×3）。
     *
     * <p><b>契约缺口降级</b>：bank internal 无路线批量接口（见 integration.RouteDirectory），
     * name 当前以「路线 #id」降级渲染；doneRate 为本地真实计算（0~100，1 位小数）。</p>
     */
    public record RouteProgressItem(Long routeId, String name, Double doneRate) {
    }
}
