package com.interviewlab.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.api.contract.dto.AiStatsSummaryDTO;
import com.interviewlab.api.contract.dto.AiTrendDTO;
import com.interviewlab.ai.mapper.ChatMessageMapper;
import com.interviewlab.ai.mapper.ChatSessionMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * I14/I15 统计与 A5102 热点限流 L1：
 * 汇总字段映射（calls/tokens/active）、趋势 days 校验（G0101）与缺失日补 0、
 * 限流窗口 key/超限判定/fail-open、Retry-After（至下一分钟）。
 */
class AiStatsAndRateLimiterTest {

    private ChatMessageMapper messageMapper;
    private ChatSessionMapper sessionMapper;
    private AiStatsService statsService;

    @BeforeEach
    void setUp() {
        messageMapper = mock(ChatMessageMapper.class);
        sessionMapper = mock(ChatSessionMapper.class);
        statsService = new AiStatsService(messageMapper, sessionMapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void summary_should_map_calls_tokens_and_active_sessions() {
        Map<String, Object> aggregate = new HashMap<>();
        aggregate.put("calls", 12L);
        aggregate.put("tokens", 3400L);
        when(messageMapper.selectMaps(any())).thenReturn(List.of(aggregate));
        when(sessionMapper.selectCount(any())).thenReturn(5L);

        AiStatsSummaryDTO summary = statsService.statsSummary();
        assertThat(summary.todayCalls()).isEqualTo(12L);
        assertThat(summary.todayTokens()).isEqualTo(3400L);
        assertThat(summary.activeSessions()).isEqualTo(5L);

        // 空聚合（当日无调用）
        when(messageMapper.selectMaps(any())).thenReturn(List.of());
        when(sessionMapper.selectCount(any())).thenReturn(0L);
        AiStatsSummaryDTO zero = statsService.statsSummary();
        assertThat(zero.todayCalls()).isZero();
        assertThat(zero.todayTokens()).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void trend_should_validate_days_and_zero_fill_missing_dates() {
        assertThatThrownBy(() -> statsService.statsTrend(0))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> statsService.statsTrend(91))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> statsService.statsTrend(null))
                .isInstanceOf(BizException.class);

        java.time.format.DateTimeFormatter fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd");
        String yesterday = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
                .minusDays(1).format(fmt);
        Map<String, Object> hit = new HashMap<>();
        hit.put("d", yesterday);
        hit.put("calls", 7L);
        when(messageMapper.selectMaps(any())).thenReturn(List.of(hit));

        List<AiTrendDTO> trend = statsService.statsTrend(3);
        assertThat(trend).hasSize(3);
        // 起止日期相对「今日」推算（东八区）+ 缺失日补 0
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        assertThat(trend.get(0).date()).isEqualTo(today.minusDays(2).format(fmt));
        assertThat(trend.get(0).aiCalls()).isZero();
        assertThat(trend.get(1).date()).isEqualTo(today.minusDays(1).format(fmt));
        assertThat(trend.get(1).aiCalls()).isEqualTo(7L);
        assertThat(trend.get(2).date()).isEqualTo(today.format(fmt));
        assertThat(trend.get(2).aiCalls()).isZero();
    }

    // ---- A5102 热点限流 ----

    @Test
    @SuppressWarnings("unchecked")
    void rate_limiter_should_increment_and_enforce_per_minute_limit() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 28, 10, 30, 20);
        Clock clock = Clock.fixed(now.toInstant(ZoneOffset.ofHours(8)),
                java.time.ZoneId.of("Asia/Shanghai"));
        AiServiceProperties properties = new AiServiceProperties();
        properties.getUpstream().setRateLimitPerMin(2);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        // 原子 INCR+EXPIRE 脚本（L2 等价：两步合并后仍逐次返回计数）
        when(redis.execute(org.mockito.ArgumentMatchers.<DefaultRedisScript<Long>>any(),
                org.mockito.ArgumentMatchers.<java.util.List<String>>any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(1L, 2L, 3L);
        AiRateLimiter limiter = new AiRateLimiter(redis, properties, clock);

        assertThat(limiter.tryAcquire(5L)).isTrue();
        assertThat(limiter.tryAcquire(5L)).isTrue();
        assertThat(limiter.tryAcquire(5L)).isFalse(); // 第 3 次 → 超 2/min 限制

        ArgumentCaptor<java.util.List<String>> keys = ArgumentCaptor.forClass(java.util.List.class);
        verify(redis, org.mockito.Mockito.times(3)).execute(
                org.mockito.ArgumentMatchers.<DefaultRedisScript<Long>>any(), keys.capture(),
                org.mockito.ArgumentMatchers.any());
        assertThat(keys.getAllValues()).allSatisfy(k ->
                assertThat(k).containsExactly("v2:ai:ratelimit:202612281030:5"));
        // Retry-After：10:30:20 → 下一分钟 10:31:00 = 40s + 1 余量
        assertThat(limiter.retryAfterSecondsToNextMinute()).isEqualTo(41L);
    }

    @Test
    void rate_limiter_should_fail_open_on_redis_error() {
        AiServiceProperties properties = new AiServiceProperties();
        properties.getUpstream().setRateLimitPerMin(2);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(org.mockito.ArgumentMatchers.<DefaultRedisScript<Long>>any(),
                org.mockito.ArgumentMatchers.<java.util.List<String>>any(),
                org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("redis down"));
        AiRateLimiter limiter = new AiRateLimiter(redis, properties,
                Clock.systemDefaultZone());
        assertThat(limiter.tryAcquire(5L)).isTrue();
    }

    @Test
    void rate_limiter_should_skip_when_limit_disabled() {
        AiServiceProperties properties = new AiServiceProperties();
        properties.getUpstream().setRateLimitPerMin(0);
        AiRateLimiter limiter = new AiRateLimiter(mock(StringRedisTemplate.class),
                properties, Clock.systemDefaultZone());
        assertThat(limiter.tryAcquire(5L)).isTrue();
    }
}
