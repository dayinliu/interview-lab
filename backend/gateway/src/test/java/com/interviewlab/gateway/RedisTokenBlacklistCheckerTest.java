package com.interviewlab.gateway;

import com.interviewlab.gateway.security.NoopTokenBlacklistChecker;
import com.interviewlab.gateway.security.RedisTokenBlacklistChecker;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Token 黑名单检查：Redis 默认实现（含 fail-open 降级）与 Noop 兜底。
 */
class RedisTokenBlacklistCheckerTest {

    @SuppressWarnings("unchecked")
    private ReactiveValueOperations<String, String> mockOps(ReactiveStringRedisTemplate template) {
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        given(template.opsForValue()).willReturn(ops);
        return ops;
    }

    @Test
    void should_return_true_when_jti_in_blacklist() {
        ReactiveStringRedisTemplate template = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mockOps(template);
        given(ops.get("lab:user:auth:blacklist:jti-1")).willReturn(Mono.just("1"));

        assertThat(new RedisTokenBlacklistChecker(template).isBlacklisted("jti-1").block()).isTrue();
    }

    @Test
    void should_return_false_when_jti_not_in_blacklist() {
        ReactiveStringRedisTemplate template = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mockOps(template);
        given(ops.get(anyString())).willReturn(Mono.empty());

        assertThat(new RedisTokenBlacklistChecker(template).isBlacklisted("jti-2").block()).isFalse();
    }

    @Test
    void should_return_false_without_redis_access_for_blank_jti() {
        ReactiveStringRedisTemplate template = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mockOps(template);

        assertThat(new RedisTokenBlacklistChecker(template).isBlacklisted("").block()).isFalse();
        assertThat(new RedisTokenBlacklistChecker(template).isBlacklisted(null).block()).isFalse();
        verify(template.opsForValue(), never()).get(anyString());
    }

    /** Redis 故障 fail-open：放行（WARN 记录），不阻断认证主链路。 */
    @Test
    void should_fail_open_when_redis_errors() {
        ReactiveStringRedisTemplate template = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mockOps(template);
        given(ops.get(anyString())).willReturn(Mono.error(new IllegalStateException("redis down")));

        assertThat(new RedisTokenBlacklistChecker(template).isBlacklisted("jti-3").block()).isFalse();
    }

    @Test
    void noop_checker_should_always_allow() {
        assertThat(new NoopTokenBlacklistChecker().isBlacklisted("anything").block()).isFalse();
    }
}
