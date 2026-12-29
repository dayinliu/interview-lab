package com.interviewlab.learning.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * svc-learning 业务配置（05 契约数值的配置化收口，默认值=冻结契约，无需外部覆盖即合规）。
 */
@ConfigurationProperties(prefix = "v2.learning")
public class LearningProperties {

    /** L14 今日复习队列单次返回上限（05 §5.4.4：≤50 条）。 */
    private int reviewTodayLimit = 50;

    /** L12 笔记内容长度上限（05 §5.4.4：≤5000 字）。 */
    private int noteMaxLength = 5000;

    /** L16 categoryRadar / L17 weakCategories 计算的强项封顶条数（≤3 由调用方截取）。 */
    private int radarMaxCategories = 8;

    /** L17 recentFavorites 返回条数（契约 ×5）。 */
    private int recentFavoritesLimit = 5;

    /** L17 routeProgress 返回条数（契约 ×3）。 */
    private int routeProgressLimit = 3;

    /** L1 bank 上架题分页扫描总量上限（过滤先于分页需全量扫描，超量截断并 WARN）。 */
    private int l1BankScanCap = 2000;

    public int getReviewTodayLimit() {
        return reviewTodayLimit;
    }

    public void setReviewTodayLimit(int reviewTodayLimit) {
        this.reviewTodayLimit = reviewTodayLimit;
    }

    public int getNoteMaxLength() {
        return noteMaxLength;
    }

    public void setNoteMaxLength(int noteMaxLength) {
        this.noteMaxLength = noteMaxLength;
    }

    public int getRadarMaxCategories() {
        return radarMaxCategories;
    }

    public void setRadarMaxCategories(int radarMaxCategories) {
        this.radarMaxCategories = radarMaxCategories;
    }

    public int getRecentFavoritesLimit() {
        return recentFavoritesLimit;
    }

    public void setRecentFavoritesLimit(int recentFavoritesLimit) {
        this.recentFavoritesLimit = recentFavoritesLimit;
    }

    public int getRouteProgressLimit() {
        return routeProgressLimit;
    }

    public void setRouteProgressLimit(int routeProgressLimit) {
        this.routeProgressLimit = routeProgressLimit;
    }

    public int getL1BankScanCap() {
        return l1BankScanCap;
    }

    public void setL1BankScanCap(int l1BankScanCap) {
        this.l1BankScanCap = l1BankScanCap;
    }
}
