package com.interviewlab.user.service;

import com.interviewlab.common.redis.KeyBuilder;
import com.interviewlab.user.config.UserServiceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 注册/登录 IP 限流（03 §3.4 U5101）：Redis 固定窗口计数，
 * key = {@code v2:user:auth:ratelimit:{action}:{ip}:{yyyyMMddHHmm}}（02 §9 db0 分区）。
 *
 * <p><b>双维度双保险</b>（rev-sec R1 F1）：IP 维度之外叠加 username 维度独立计数
 * （key 前缀 {@code ratelimit:u:{action}}），两维度均放行才放行——
 * 防 XFF 伪造换 IP 绕过单账号爆破/批量注册（IP 维度），也防同 IP 正常用户被
 * 单一账号滥用连带误伤不至完全漏防（username 维度）。</p>
 *
 * <p>Redis 不可用时 fail-open（放行并 WARN）——限流是防滥用强化手段，
 * 不应因缓存抖动阻断注册/登录主链路（与网关黑名单 fail-open 同策略）。</p>
 */
@Component
public class AuthRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AuthRateLimiter.class);

    public static final String ACTION_REGISTER = "register";
    public static final String ACTION_LOGIN = "login";

    /** 窗口计数过期余量（秒），防窗口边界处提前失效。 */
    private static final long KEY_TTL_SECONDS = 70;

    /** username 维度计数 key 前缀（windowKey 内与 {@code ratelimit:} 前缀拼接后为 ratelimit:u:{action}）。 */
    private static final String USERNAME_DIMENSION_PREFIX = "u:";

    /** 未知用户名占位（null/空 username 的请求按占位符计数，不跳过）。 */
    private static final String UNKNOWN_USERNAME = "-";

    /** 未知 IP 占位（rev-sec R1 F1：XFF 末跳非法格式 → clientIp 返回 null，限流键退化为固定键）。 */
    private static final String UNKNOWN_IP = "-";

    private static final DateTimeFormatter WINDOW_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");

    private final StringRedisTemplate redis;
    private final UserServiceProperties properties;

    public AuthRateLimiter(StringRedisTemplate redis, UserServiceProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /**
     * 尝试获取一次操作额度；IP 或 username 任一维度超限返回 false（调用方抛 U5101）。
     *
     * @param action   {@link #ACTION_REGISTER} / {@link #ACTION_LOGIN}
     * @param ip       客户端 IP（网关 X-Forwarded-For 末跳/网关重写后单跳，或直连 remoteAddr）
     * @param username 请求携带的登录名（双维度双保险的 username 维度）
     */
    public boolean tryAcquire(String action, String ip, String username) {
        if (!properties.getRateLimit().isEnabled()) {
            return true;
        }
        int limit = ACTION_REGISTER.equals(action)
                ? properties.getRateLimit().getRegisterPerMinute()
                : properties.getRateLimit().getLoginPerMinute();
        try {
            long ipCount = incrementWithExpire(windowKey(action,
                    ip == null || ip.isBlank() ? UNKNOWN_IP : ip));
            long nameCount = incrementWithExpire(windowKey("u:" + action,
                    username == null || username.isBlank() ? UNKNOWN_USERNAME : username));
            return ipCount <= limit && nameCount <= limit;
        } catch (Exception e) {
            log.warn("[RateLimit] Redis 计数失败，fail-open 放行 action={}, ip={}", action, ip, e);
            return true;
        }
    }

    /**
     * INCR 后幂等 EXPIRE（rev-style 快改：首次判 count==1 再 EXPIRE 存在「首次 EXPIRE
     * 失败 → 键永不过期 → 窗口计数永久累计」缺口；窗口 key 天然按分钟分片，
     * 每次幂等续期只延后孤儿键清理、不影响窗口语义）。
     */
    private long incrementWithExpire(String key) {
        Long count = redis.opsForValue().increment(key);
        if (count == null) {
            throw new IllegalStateException("Redis INCR 返回 null: " + key);
        }
        redis.expire(key, Duration.ofSeconds(KEY_TTL_SECONDS));
        return count;
    }

    private static String windowKey(String action, String identity) {
        String window = WINDOW_FORMAT.format(ZonedDateTime.ofInstant(Instant.now(), ZoneOffset.ofHours(8)));
        return KeyBuilder.build(KeyBuilder.SVC_USER, KeyBuilder.DOMAIN_AUTH,
                "ratelimit:" + action + ":" + identity + ":" + window);
    }
}
