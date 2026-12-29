package com.interviewlab.admin.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * svc-admin 配置绑定（v2.admin.*）。
 * 驾驶舱聚合缓存：Redis db5（02 §9），统计计数允许分钟级误差——TTL 默认 60s，
 * 0 = 关闭（L2 IT 对账断言直查，避免缓存干扰确定性）。
 */
@ConfigurationProperties(prefix = "v2.admin")
public class AdminServiceProperties {

    /** 聚合 Feign 并发线程池大小（五服务汇总 + 趋势，各自独立并发）。 */
    private int aggregationThreads = 6;

    /** 单个 Feign 聚合调用的兜底超时秒（Feign read 3s 之外的 orTimeout 双保险）。 */
    private long aggregationTimeoutSeconds = 4;

    /** 驾驶舱聚合缓存 TTL 秒（0=关闭）。 */
    private int cacheTtlSeconds = 60;

    public int getAggregationThreads() {
        return aggregationThreads;
    }

    public void setAggregationThreads(int aggregationThreads) {
        this.aggregationThreads = aggregationThreads;
    }

    public long getAggregationTimeoutSeconds() {
        return aggregationTimeoutSeconds;
    }

    public void setAggregationTimeoutSeconds(long aggregationTimeoutSeconds) {
        this.aggregationTimeoutSeconds = aggregationTimeoutSeconds;
    }

    public int getCacheTtlSeconds() {
        return cacheTtlSeconds;
    }

    public void setCacheTtlSeconds(int cacheTtlSeconds) {
        this.cacheTtlSeconds = cacheTtlSeconds;
    }
}
