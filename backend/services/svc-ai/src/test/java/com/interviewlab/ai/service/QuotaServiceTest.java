package com.interviewlab.ai.service;

import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.ai.entity.AiQuotaDaily;
import com.interviewlab.ai.mapper.AiQuotaDailyMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配额 L1（06 §2 必测清单：svc-ai 配额日切；算法类 ≥80% 覆盖目标）：
 * 原子消耗判定/超限 A5101+Retry-After、日切换 key、limit 快照落库、
 * Redis 失败 → DB 行级兜底、配置读取降级链（Redis→DB→yml）。
 */
class QuotaServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 28, 10, 30, 0);
    private static final Clock CLOCK = Clock.fixed(NOW.toInstant(ZoneOffset.ofHours(8)),
            java.time.ZoneId.of("Asia/Shanghai"));

    private StringRedisTemplate redis;
    @SuppressWarnings("unchecked")
    private final HashOperations<String, Object, Object> hash = mock(HashOperations.class);
    private AiQuotaDailyMapper quotaMapper;
    private QuotaService quotaService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        quotaMapper = mock(AiQuotaDailyMapper.class);
        AiServiceProperties properties = new AiServiceProperties();
        properties.getQuota().setChatDailyLimit(20);
        properties.getQuota().setInterviewDailyLimit(3);
        when(redis.opsForHash()).thenReturn(hash);
        quotaService = new QuotaService(redis, quotaMapper, properties, CLOCK);
    }

    @Test
    void consume_should_return_used_count_and_snapshot_row_when_under_limit() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn("1");
        when(quotaMapper.selectOne(any())).thenReturn(rowOf(0, 0));

        long used = quotaService.consume(5L, QuotaService.QuotaType.CHAT);

        assertThat(used).isEqualTo(1L);
        // limit 快照与当日 used 同事务写入（04 §3.5：管理端改配置不影响已发额度）
        ArgumentCaptor<AiQuotaDaily> captor = ArgumentCaptor.forClass(AiQuotaDaily.class);
        verify(quotaMapper).updateById(captor.capture());
        assertThat(captor.getValue().getQuotaDate()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(captor.getValue().getChatUsed()).isEqualTo(1);
        assertThat(captor.getValue().getChatLimit()).isEqualTo(20);
    }

    @Test
    void consume_should_throw_a5101_with_retry_after_when_quota_exhausted() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn("-1");

        assertThatThrownBy(() -> quotaService.consume(5L, QuotaService.QuotaType.CHAT))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A5101);
                    // 10:30 → 次日 0 点 = 13.5h = 48600s（+1 余量）
                    assertThat(e.getRetryAfterSeconds()).isEqualTo(48601L);
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void consume_should_use_day_scoped_key_so_day_rollover_starts_fresh() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn("1");

        quotaService.consume(5L, QuotaService.QuotaType.CHAT);

        // 日切：key 按 20261228 分片（02 §9 冻结形制 v2:ai:quota:{yyyyMMdd}:{uid}）
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(redis).execute(any(RedisScript.class), keys.capture(), args.capture());
        assertThat(keys.getValue().get(0)).isEqualTo("v2:ai:quota:20261228:5");
        assertThat(args.getValue()[0]).isEqualTo("chat");
        assertThat(args.getValue()[1]).isEqualTo("20");
        // 过期时间 = 次日 0 点 + 60s 余量
        assertThat(args.getValue()[4]).isEqualTo(String.valueOf(
                LocalDateTime.of(2026, 12, 29, 0, 0).toInstant(ZoneOffset.ofHours(8)).toEpochMilli() + 60_000));
    }

    @Test
    void consume_should_fall_back_to_db_row_when_redis_fails() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new IllegalStateException("redis down"));
        // ensureTodayRow：首次无行 → insert；随后读回
        when(quotaMapper.selectOne(any()))
                .thenReturn(null)
                .thenReturn(rowOf(0, 1));
        when(quotaMapper.update(eq(null), any())).thenReturn(1);

        long used = quotaService.consume(7L, QuotaService.QuotaType.INTERVIEW);

        assertThat(used).isEqualTo(1L);
        verify(quotaMapper).insert(any(AiQuotaDaily.class));
        // 条件自增（used < limit）命中 1 行
        verify(quotaMapper).update(eq(null), any());
    }

    @Test
    void consume_via_db_should_throw_a5101_when_no_row_updated() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new IllegalStateException("redis down"));
        when(quotaMapper.selectOne(any())).thenReturn(rowOf(3, 3));
        // 3/3 已用满 → 条件自增 0 行
        when(quotaMapper.update(eq(null), any())).thenReturn(0);

        assertThatThrownBy(() -> quotaService.consume(7L, QuotaService.QuotaType.INTERVIEW))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.A5101));
    }

    @Test
    void usage_should_read_redis_counter_with_config_limit() {
        when(hash.get("v2:ai:quota:20261228:5", "chat")).thenReturn("4");
        when(hash.get("v2:ai:quota:config", "chatDailyLimit")).thenReturn("20");
        when(hash.get("v2:ai:quota:config", "interviewDailyLimit")).thenReturn("3");

        QuotaService.QuotaUsage usage = quotaService.usage(5L, QuotaService.QuotaType.CHAT);

        assertThat(usage.used()).isEqualTo(4L);
        assertThat(usage.limit()).isEqualTo(20L);
        verify(quotaMapper, never()).selectOne(any());
    }

    @Test
    void config_should_degrade_to_latest_db_snapshot_then_yml_default() {
        // 1) Redis 无配置
        when(hash.get("v2:ai:quota:config", "chatDailyLimit")).thenReturn(null);
        // 2) DB 有快照行 → 用 limit 快照
        AiQuotaDaily latest = new AiQuotaDaily();
        latest.setChatLimit(50);
        latest.setInterviewLimit(5);
        when(quotaMapper.selectList(any())).thenReturn(List.of(latest));
        assertThat(quotaService.currentConfig())
                .isEqualTo(new QuotaService.QuotaConfig(50, 5));

        // 3) DB 无行 → yml 默认
        when(quotaMapper.selectList(any())).thenReturn(List.of());
        assertThat(quotaService.currentConfig())
                .isEqualTo(new QuotaService.QuotaConfig(20, 3));
    }

    @Test
    void config_should_fail_open_to_db_when_redis_read_throws() {
        when(hash.get(any(), any())).thenThrow(new IllegalStateException("redis down"));
        when(quotaMapper.selectList(any())).thenReturn(List.of());
        assertThat(quotaService.currentConfig())
                .isEqualTo(new QuotaService.QuotaConfig(20, 3));
    }

    @Test
    void save_config_should_write_both_limits_to_redis_config_hash() {
        quotaService.saveConfig(30, 4);
        verify(hash).put("v2:ai:quota:config", "chatDailyLimit", "30");
        verify(hash).put("v2:ai:quota:config", "interviewDailyLimit", "4");
    }

    @Test
    void ensure_row_should_tolerate_duplicate_key_race() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new IllegalStateException("redis down"));
        when(quotaMapper.selectOne(any())).thenReturn(null, rowOf(1, 0));
        doThrow(new DuplicateKeyException("uk_user_date")).when(quotaMapper).insert(any(AiQuotaDaily.class));
        when(quotaMapper.update(eq(null), any())).thenReturn(1);

        long used = quotaService.consume(9L, QuotaService.QuotaType.CHAT);
        assertThat(used).isEqualTo(1L);
    }

    // ---- helpers ----

    private AiQuotaDaily rowOf(int chatUsed, int interviewUsed) {
        AiQuotaDaily row = new AiQuotaDaily();
        row.setId(1L);
        row.setUserId(7L);
        row.setQuotaDate(LocalDate.of(2026, 12, 28));
        row.setChatUsed(chatUsed);
        row.setChatLimit(20);
        row.setInterviewUsed(interviewUsed);
        row.setInterviewLimit(3);
        return row;
    }
}
