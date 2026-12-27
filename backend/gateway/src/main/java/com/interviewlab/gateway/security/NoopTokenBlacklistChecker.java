package com.interviewlab.gateway.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * 无 Redis 时的兜底实现（恒放行）：仅当 Redis 装配被排除时激活（离线开发/极端场景）。
 * 生产/本地 compose 必须使用 {@link RedisTokenBlacklistChecker}。
 */
public class NoopTokenBlacklistChecker implements TokenBlacklistChecker {

    private static final Logger log = LoggerFactory.getLogger(NoopTokenBlacklistChecker.class);

    public NoopTokenBlacklistChecker() {
        log.warn("[Blacklist] Redis 未装配，Token 黑名单检查降级为恒放行（仅限离线开发）");
    }

    @Override
    public Mono<Boolean> isBlacklisted(String jti) {
        return Mono.just(false);
    }
}
