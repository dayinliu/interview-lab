package com.interviewlab.gateway.config;

import com.interviewlab.gateway.security.NoopTokenBlacklistChecker;
import com.interviewlab.gateway.security.RedisTokenBlacklistChecker;
import com.interviewlab.gateway.security.TokenBlacklistChecker;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

/**
 * TokenBlacklistChecker 装配：有 Reactive Redis → Redis 默认实现；
 * 否则 Noop 兜底（WARN）。可插拔：测试/自定义场景直接注册自己的 {@link TokenBlacklistChecker} bean 即可。
 */
@AutoConfiguration(after = RedisReactiveAutoConfiguration.class)
public class TokenBlacklistAutoConfiguration {

    @Bean
    @ConditionalOnBean(ReactiveStringRedisTemplate.class)
    @ConditionalOnMissingBean(TokenBlacklistChecker.class)
    public TokenBlacklistChecker redisTokenBlacklistChecker(ReactiveStringRedisTemplate redisTemplate) {
        return new RedisTokenBlacklistChecker(redisTemplate);
    }

    @Bean
    @ConditionalOnMissingBean(TokenBlacklistChecker.class)
    public TokenBlacklistChecker noopTokenBlacklistChecker() {
        return new NoopTokenBlacklistChecker();
    }
}
