package com.interviewlab.ai.service;

import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.common.redis.KeyBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * AI 热点限流（05 A5102 / 02 §7：/api/ai/** 热点参数(uid) 20 次/分钟的第二道防线，
 * 网关层之外的服务侧自我保护）：Redis 固定窗口计数，
 * key = {@code v2:ai:ratelimit:{yyyyMMddHHmm}:{userId}}（db4 分区）。
 *
 * <p>覆盖 I7/I8/I9/I10 四个高频端点；Redis 不可用 fail-open（与 svc-user
 * AuthRateLimiter 同策略：限流是防滥用强化，不阻断主链路）。</p>
 */
@Component
public class AiRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AiRateLimiter.class);

    private static final ZoneId ZONE_CN = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter WINDOW_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");

    /** 窗口计数过期余量秒（幂等续期，防首次 EXPIRE 失败成孤儿键）。 */
    static final long KEY_TTL_SECONDS = 70L;

    /**
     * 原子「INCR+EXPIRE」脚本（改进项：非原子两步在首增后进程死亡会留孤儿键）。
     * 返回自增后计数。
     */
    static final String INCR_SCRIPT = """
            local count = redis.call('INCR', KEYS[1])
            redis.call('EXPIRE', KEYS[1], ARGV[1])
            return count
            """;

    private final DefaultRedisScript<Long> incrScript = new DefaultRedisScript<>(INCR_SCRIPT, Long.class);

    private final StringRedisTemplate redis;
    private final AiServiceProperties properties;
    private final Clock clock;

    public AiRateLimiter(StringRedisTemplate redis, AiServiceProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    /** 尝试获取一次调用额度；超限返回 false（调用方抛 429 A5102）。 */
    public boolean tryAcquire(long userId) {
        int limit = properties.getUpstream().getRateLimitPerMin();
        if (limit <= 0) {
            return true;
        }
        try {
            Long count = redis.execute(incrScript, List.of(windowKey(userId)),
                    String.valueOf(KEY_TTL_SECONDS));
            if (count == null) {
                throw new IllegalStateException("Redis INCR 返回 null");
            }
            return count <= limit;
        } catch (Exception e) {
            log.warn("[RateLimit] Redis 计数失败，fail-open 放行 userId={}: {}", userId, e.toString());
            return true;
        }
    }

    /** A5102 Retry-After：至下一分钟窗口的秒数（含 1s 余量）。 */
    public long retryAfterSecondsToNextMinute() {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(ZONE_CN));
        ZonedDateTime nextMinute = now.plusMinutes(1).withSecond(0).withNano(0);
        return Math.max(1L, Duration.between(now, nextMinute).getSeconds() + 1L);
    }

    private String windowKey(long userId) {
        String window = WINDOW_FORMAT.format(ZonedDateTime.now(clock.withZone(ZONE_CN)));
        return KeyBuilder.build(KeyBuilder.SVC_AI, "ratelimit",
                window + ":" + userId);
    }
}
