package com.interviewlab.gateway.security;

import reactor.core.publisher.Mono;

/**
 * Token 黑名单检查（可插拔，02 §4）：logout 将 access 的 jti 写入 Redis 黑名单
 * （TTL=剩余有效期）；网关认证时校验。默认实现 {@code RedisTokenBlacklistChecker}。
 */
public interface TokenBlacklistChecker {

    /** jti 是否在黑名单。 */
    Mono<Boolean> isBlacklisted(String jti);
}
