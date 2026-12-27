package com.interviewlab.gateway.security;

import com.interviewlab.common.redis.KeyBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Mono;

/**
 * Redis 默认实现：key 规范 {@code lab:user:auth:blacklist:{jti}}（02 §9 db0 = svc-user 分区）。
 * Redis 故障时 fail-open（放行并 WARN）——黑名单是退出失效的强化手段，
 * 不应因缓存抖动阻断全站认证；密钥本体验签仍然有效。
 */
public class RedisTokenBlacklistChecker implements TokenBlacklistChecker {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenBlacklistChecker.class);

    private final ReactiveStringRedisTemplate redis;

    public RedisTokenBlacklistChecker(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Boolean> isBlacklisted(String jti) {
        if (jti == null || jti.isBlank()) {
            return Mono.just(false);
        }
        String key = KeyBuilder.build(KeyBuilder.SVC_USER, KeyBuilder.DOMAIN_AUTH, "blacklist:" + jti);
        return redis.opsForValue().get(key)
                .map(value -> true)
                .defaultIfEmpty(false)
                .onErrorResume(e -> {
                    log.warn("[Blacklist] Redis 查询失败，fail-open 放行 jti={}", jti, e);
                    return Mono.just(false);
                });
    }
}
