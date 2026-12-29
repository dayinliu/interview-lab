package com.interviewlab.admin.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.admin.config.AdminServiceProperties;
import com.interviewlab.common.redis.KeyBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 驾驶舱聚合缓存（02 §9 db5 分区，key 形制 {@code v2:admin:cache:dashboard:*}）。
 * TTL 取 v2.admin.cache-ttl-seconds（默认 60s，「统计计数允许分钟级误差」口径）；
 * 0 = 关闭（L2 对账断言直查；Redis 异常 fail-open 直查）。
 */
@Component
public class DashboardCache {

    private static final Logger log = LoggerFactory.getLogger(DashboardCache.class);

    private final StringRedisTemplate redis;
    private final AdminServiceProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DashboardCache(StringRedisTemplate redis, AdminServiceProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** 读缓存 → 未命中/关闭/异常时经 loader 直查并回填。 */
    public <T> T load(String keySuffix, com.fasterxml.jackson.core.type.TypeReference<T> type,
                      Supplier<T> loader) {
        int ttl = properties.getCacheTtlSeconds();
        String key = KeyBuilder.build(KeyBuilder.SVC_ADMIN, KeyBuilder.DOMAIN_CACHE,
                "dashboard:" + keySuffix);
        if (ttl <= 0) {
            return loader.get();
        }
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return objectMapper.readValue(cached, type);
            }
        } catch (Exception e) {
            log.warn("[DashboardCache] 读取失败（直查）: {}", e.toString());
        }
        T value = loader.get();
        try {
            redis.opsForValue().set(key, objectMapper.writeValueAsString(value),
                    Duration.ofSeconds(ttl));
        } catch (Exception e) {
            log.warn("[DashboardCache] 回填失败（不影响响应）: {}", e.toString());
        }
        return value;
    }
}
