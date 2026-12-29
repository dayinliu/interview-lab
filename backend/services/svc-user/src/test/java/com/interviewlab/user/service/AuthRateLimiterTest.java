package com.interviewlab.user.service;

import com.interviewlab.user.config.UserServiceProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

/**
 * 注册/登录限流（U5101）：固定窗口阈值边界、IP+username 双维度双保险（rev-sec F1）、
 * INCR 后幂等 EXPIRE（孤儿键防线）、Redis 故障 fail-open。
 */
class AuthRateLimiterTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
    private final StringRedisTemplate redis = Mockito.mock(StringRedisTemplate.class);
    private UserServiceProperties properties;
    private AuthRateLimiter limiter;

    @BeforeEach
    void setUp() {
        given(redis.opsForValue()).willReturn(valueOps);
        properties = new UserServiceProperties();
        properties.getRateLimit().setRegisterPerMinute(2);
        properties.getRateLimit().setLoginPerMinute(3);
        limiter = new AuthRateLimiter(redis, properties);
    }

    /** 进程内按 key 独立计数（模拟 Redis INCR：IP/username 两维度计数互不串值）。 */
    private void fakeRedisIncr() {
        Map<String, Long> counters = new ConcurrentHashMap<>();
        given(valueOps.increment(anyString())).willAnswer(inv ->
                counters.merge(inv.getArgument(0), 1L, Long::sum));
    }

    @Test
    void should_block_register_when_ip_window_count_exceeds_limit() {
        fakeRedisIncr();
        // 注册上限 2（同 IP 不同用户名仍共享 IP 维度计数）：第 1、2 次放行，第 3 次拦截
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, "1.1.1.1", "alice")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, "1.1.1.1", "bob")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, "1.1.1.1", "carol")).isFalse();
    }

    @Test
    void should_block_login_when_ip_window_count_exceeds_limit() {
        fakeRedisIncr();
        // 登录上限 3：第 4 次拦截
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "1.1.1.1", "alice")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "1.1.1.1", "alice")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "1.1.1.1", "alice")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "1.1.1.1", "alice")).isFalse();
    }

    @Test
    void should_block_when_username_dimension_exceeds_even_with_rotating_ips() {
        fakeRedisIncr();
        // 双维度双保险（rev-sec F1）：XFF 伪造轮换 IP 每次都算新 IP（IP 维度恒为 1），
        // 但同一 username 维度累计超限 → 拦截，防单账号爆破
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "9.0.0.1", "victim")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "9.0.0.2", "victim")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "9.0.0.3", "victim")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "9.0.0.4", "victim")).isFalse();
    }

    @Test
    void should_always_refresh_key_ttl_idempotently_after_incr() {
        // 幂等 EXPIRE：INCR 后无条件续期（首判 count==1 再 EXPIRE 存在首次失败即孤儿键缺口）
        fakeRedisIncr();
        limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, "3.3.3.3", "alice");
        limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, "3.3.3.3", "alice");
        verify(redis, atLeastOnce()).expire(contains("ratelimit:register:3.3.3.3"), eq(Duration.ofSeconds(70)));
        verify(redis, atLeastOnce()).expire(contains("ratelimit:u:register:alice"), eq(Duration.ofSeconds(70)));
    }

    @Test
    void should_fail_open_when_redis_unavailable() {
        given(valueOps.increment(anyString())).willThrow(new IllegalStateException("redis down"));
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, "1.1.1.1", "alice")).isTrue();
    }

    @Test
    void should_degrade_null_or_blank_ip_to_fixed_key() {
        fakeRedisIncr();
        // rev-sec R1 F1：XFF 末跳非法格式 → clientIp 返回 null → IP 维度退化为固定键 "-"，
        // 全部未知 IP 请求共享同一 IP 维度计数（不会按攻击值各立新键）
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, null, "alice")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, null, "bob")).isTrue();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, null, "carol")).isFalse();
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, "  ", "dave")).isFalse();
        // 固定键落点：未知 IP 占位键与 username 维度键互不影响（IP 固定键累计 4 次计数）
        verify(valueOps, atLeastOnce()).increment(contains("ratelimit:register:-:"));
        verify(valueOps).increment(contains("ratelimit:u:register:dave"));
    }

    @Test
    void should_pass_all_when_disabled() {
        properties.getRateLimit().setEnabled(false);
        given(valueOps.increment(anyString())).willThrow(new IllegalStateException("must not be called"));
        assertThat(limiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, "1.1.1.1", "alice")).isTrue();
    }
}
