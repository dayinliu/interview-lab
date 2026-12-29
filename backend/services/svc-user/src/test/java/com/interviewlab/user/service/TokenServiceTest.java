package com.interviewlab.user.service;

import com.interviewlab.common.security.JwtTokenUtil;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.entity.SysUser;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 双 Token 服务（06 §2 必测：JWT 解析过期/篡改、refresh 轮换一次性、登出黑名单）。
 */
class TokenServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789abcdef-UNIT-TEST-ONLY";

    private JwtTokenUtil jwt;
    private StringRedisTemplate redis;
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
    private TokenService tokenService;

    private SysUser user;

    @BeforeEach
    void setUp() {
        jwt = new JwtTokenUtil(SECRET);
        redis = Mockito.mock(StringRedisTemplate.class);
        given(redis.opsForValue()).willReturn(valueOps);
        tokenService = new TokenService(jwt, redis);
        user = new SysUser();
        user.setId(42L);
        user.setUsername("alice");
        user.setRole("USER");
    }

    // ---- 签发与解析 ----

    @Test
    void should_issue_pair_with_distinct_jti_and_pair_mapping() {
        TokenService.TokenPair pair = tokenService.issuePair(user);
        assertThat(pair.accessToken()).isNotEqualTo(pair.refreshToken());
        assertThat(pair.expiresIn()).isEqualTo(7200L);

        Claims access = jwt.parse(pair.accessToken());
        Claims refresh = jwt.parse(pair.refreshToken());
        assertThat(jwt.isRefreshToken(refresh)).isTrue();
        assertThat(jwt.isRefreshToken(access)).isFalse();
        assertThat(access.getId()).isEqualTo(pair.accessJti());
        // pair 映射 TTL=refresh 有效期
        verify(valueOps).set(anyString(), eq(pair.refreshJti()), eq(Duration.ofSeconds(604800)));
    }

    @Test
    void should_reject_bearer_missing_or_malformed() {
        assertThatThrownBy(() -> tokenService.parseBearer(null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0201));
        assertThatThrownBy(() -> tokenService.parseBearer("Basic abc"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> tokenService.parseBearer("Bearer "))
                .isInstanceOf(BizException.class);
    }

    @Test
    void should_reject_tampered_or_expired_token_with_g0201() {
        // 篡改签名
        assertThatThrownBy(() -> tokenService.parseBearer("Bearer " + jwt.generateAccessToken(1L, "x", "USER", "t1") + "x"))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0201));
        // 过期（负 TTL 构造）
        String expired = jwt.generateTokenWithTtl(1L, "t2", "refresh", -60);
        assertThatThrownBy(() -> tokenService.parseBearer("Bearer " + expired))
                .isInstanceOf(BizException.class);
    }

    // ---- 黑名单 ----

    @Test
    void should_consume_refresh_atomically_via_set_if_absent() {
        Claims refresh = jwt.parse(jwt.generateRefreshToken(42L, "r-jti-1"));
        given(valueOps.setIfAbsent(eq("v2:user:auth:blacklist:r-jti-1"), eq("1"), any(Duration.class)))
                .willReturn(true);
        assertThat(tokenService.consumeRefresh(refresh)).isTrue();
        // SET NX 原子占位（rev-arch R1 F-ARCH-05a），TTL = 剩余有效期 + 60s 余量
        verify(valueOps).setIfAbsent(eq("v2:user:auth:blacklist:r-jti-1"), eq("1"), any(Duration.class));
    }

    @Test
    void should_report_replay_when_placeholder_already_held() {
        Claims refresh = jwt.parse(jwt.generateRefreshToken(42L, "r-jti-replay"));
        given(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).willReturn(false);
        // 已被消费过（重放）→ false，调用方抛 G0201
        assertThat(tokenService.consumeRefresh(refresh)).isFalse();
    }

    @Test
    void should_consume_refresh_concurrently_exactly_one_winner() throws Exception {
        // rev-arch R1 F-ARCH-05a：两线程 CountDownLatch 同发同一 refresh，
        // SET NX 原子占位下恰一次成功、一次失败（false → 调用方 G0201）
        Claims refresh = jwt.parse(jwt.generateRefreshToken(42L, "r-jti-race"));
        // 线程安全的原子占位（等价 Redis SET NX 语义）
        java.util.concurrent.ConcurrentHashMap<String, String> store = new java.util.concurrent.ConcurrentHashMap<>();
        given(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .willAnswer(inv -> store.putIfAbsent(inv.getArgument(0, String.class),
                        inv.getArgument(1, String.class)) == null);

        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> {
                start.await();
                return tokenService.consumeRefresh(refresh);
            });
            var second = pool.submit(() -> {
                start.await();
                return tokenService.consumeRefresh(refresh);
            });
            start.countDown();
            boolean r1 = first.get();
            boolean r2 = second.get();
            assertThat(r1 ^ r2)
                    .as("并发双发同一 refresh：恰一次消费成功一次失败，不存在双双成功/双双失败")
                    .isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void should_fail_closed_when_refresh_placeholder_write_fails() {
        Claims refresh = jwt.parse(jwt.generateRefreshToken(42L, "r-jti-2"));
        given(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .willThrow(new IllegalStateException("redis down"));
        assertThatThrownBy(() -> tokenService.consumeRefresh(refresh))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G5301));
    }

    @Test
    void should_fail_closed_when_refresh_placeholder_result_unknown() {
        Claims refresh = jwt.parse(jwt.generateRefreshToken(42L, "r-jti-null"));
        given(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).willReturn(null);
        // null = 占位结果未知（管道/事务）→ fail-closed G5301，不可误报为重放 G0201
        assertThatThrownBy(() -> tokenService.consumeRefresh(refresh))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G5301));
    }

    @Test
    void should_reject_refresh_without_jti_as_unconsumable() {
        Claims refresh = jwt.parse(jwt.generateRefreshToken(42L, null));
        assertThat(tokenService.consumeRefresh(refresh)).isFalse();
    }

    @Test
    void should_fail_open_when_blacklist_read_fails() {
        given(redis.hasKey(anyString())).willThrow(new IllegalStateException("redis down"));
        assertThat(tokenService.isBlacklisted("some-jti")).isFalse();
    }

    @Test
    void should_logout_blacklist_access_and_paired_refresh() {
        TokenService.TokenPair pair = tokenService.issuePair(user);
        Claims access = jwt.parse(pair.accessToken());
        given(valueOps.get("v2:user:auth:pair:" + pair.accessJti())).willReturn(pair.refreshJti());

        tokenService.logoutByAccessToken(access);

        verify(valueOps).set(eq("v2:user:auth:blacklist:" + pair.accessJti()), eq("1"), any(Duration.class));
        verify(valueOps).set(eq("v2:user:auth:blacklist:" + pair.refreshJti()), eq("1"),
                eq(Duration.ofSeconds(604800)));
    }

    @Test
    void should_logout_tolerate_missing_pair_mapping() {
        Claims access = jwt.parse(jwt.generateAccessToken(42L, "alice", "USER", "solo-jti"));
        given(valueOps.get(anyString())).willReturn(null);
        tokenService.logoutByAccessToken(access);
        // 仅 access 本体一次黑名单写入（pair 缺失时无 refresh 连带写入）
        verify(valueOps).set(eq("v2:user:auth:blacklist:solo-jti"), eq("1"), any(Duration.class));
        verify(valueOps, Mockito.times(1)).set(anyString(), eq("1"), any(Duration.class));
    }
}
