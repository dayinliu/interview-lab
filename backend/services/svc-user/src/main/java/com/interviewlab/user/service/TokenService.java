package com.interviewlab.user.service;

import com.interviewlab.common.redis.KeyBuilder;
import com.interviewlab.common.security.JwtTokenUtil;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.entity.SysUser;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

/**
 * 双 Token 服务（02 §4 / 05 §5.4.1，svc-user 为除 gateway 外唯一签发方）：
 *
 * <ul>
 *   <li><b>签发</b>：access（默认 2h，claims uid/uname/role/jti）+ refresh（默认 7d，
 *       claims uid/jti/type=refresh）；登录时记录 {@code pair:{accessJti} → refreshJti}
 *       映射（TTL=refresh 有效期），供登出时连带作废同会话 refresh；</li>
 *   <li><b>黑名单</b>：Redis {@code v2:user:auth:blacklist:{jti}}——与 gateway
 *       {@code RedisTokenBlacklistChecker} 读取同一 keyspace（db0 分区），登出的 access、
 *       已消费的 refresh 一律落黑名单，TTL=Token 剩余有效期（防名单先于 Token 过期）；</li>
 *   <li><b>refresh 一次性</b>（06 §2「refresh 轮换一次性」）：SET NX 原子占位消费，
 *       并发重放恰好一次成功，重放报 G0201（无效/已用同码，05 A3）；
 *       A3 契约仅返回新 access，不轮换 refresh；</li>
 *   <li><b>失败语义</b>：黑名单写失败 fail-closed（G5301，宁可刷新失败不可留重放窗口）；
 *       黑名单读失败 fail-open（与 gateway 读侧同策略，签名验签不受影响）。</li>
 * </ul>
 */
@Service
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);

    /** 过期名单 TTL 安全余量（秒），吸收网关/服务时钟微差。 */
    private static final long BLACKLIST_TTL_SAFETY_SECONDS = 60;

    private final JwtTokenUtil jwtTokenUtil;
    private final StringRedisTemplate redis;

    public TokenService(JwtTokenUtil jwtTokenUtil, StringRedisTemplate redis) {
        this.jwtTokenUtil = jwtTokenUtil;
        this.redis = redis;
    }

    /** 双 Token 签发结果。 */
    public record TokenPair(String accessToken, String refreshToken, long expiresIn,
                            String accessJti, String refreshJti) {
    }

    /** 为用户签发新会话的 access + refresh，并记录 access↔refresh 配对（登出连带作废用）。 */
    public TokenPair issuePair(SysUser user) {
        String accessJti = newJti();
        String refreshJti = newJti();
        String access = jwtTokenUtil.generateAccessToken(user.getId(), user.getUsername(), user.getRole(), accessJti);
        String refresh = jwtTokenUtil.generateRefreshToken(user.getId(), refreshJti);
        try {
            redis.opsForValue().set(pairKey(accessJti), refreshJti,
                    Duration.ofSeconds(jwtTokenUtil.getRefreshTtlSeconds()));
        } catch (Exception e) {
            // 配对缓存失败仅削弱「登出连带作废 refresh」的完整性，不阻断登录主链路
            log.warn("[Token] pair 映射写入失败，本次会话登出仅作废 access jti={}", accessJti, e);
        }
        return new TokenPair(access, refresh, jwtTokenUtil.getAccessTtlSeconds(), accessJti, refreshJti);
    }

    /** 签发单个 access Token（A3 刷新 / 微信 mock 登录用）。 */
    public String issueAccessToken(SysUser user) {
        return jwtTokenUtil.generateAccessToken(user.getId(), user.getUsername(), user.getRole(), newJti());
    }

    /**
     * 验签并解析 Bearer Token；缺失/格式错/签名非法/过期一律 G0201（05 A3）。
     */
    public Claims parseBearer(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new BizException(ErrorCode.G0201);
        }
        String token = authorization.substring("Bearer ".length()).trim();
        if (token.isEmpty()) {
            throw new BizException(ErrorCode.G0201);
        }
        try {
            return jwtTokenUtil.parse(token);
        } catch (Exception e) {
            // 不泄露异常细节（防枚举/探测），仅记录异常类型（03 §5 脱敏红线：Token 本体不落日志）
            log.warn("[Token] Bearer 解析失败: {}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.G0201);
        }
    }

    /** jti 是否在黑名单（读失败 fail-open，放行）。 */
    public boolean isBlacklisted(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        try {
            Boolean hasKey = redis.hasKey(blacklistKey(jti));
            return Boolean.TRUE.equals(hasKey);
        } catch (Exception e) {
            log.warn("[Token] 黑名单查询失败，fail-open 放行 jti 查询", e);
            return false;
        }
    }

    /**
     * 消费一次性 refresh（rev-arch R1 F-ARCH-05a / rev-sec F3）：
     * {@code SET NX}（setIfAbsent）原子占位黑名单键——同一 jti 并发重放恰好一次成功，
     * 消除「isBlacklisted 检查 → 消费」两步间的 check-then-act 竞态窗口。
     *
     * @return true=本次消费成功（首次）；false=已被消费过（重放，调用方抛 G0201）
     * @throws BizException G5301 黑名单占位写失败（fail-closed，宁可刷新失败不留重放窗口）
     */
    public boolean consumeRefresh(Claims refreshClaims) {
        String jti = refreshClaims.getId();
        if (jti == null || jti.isBlank()) {
            // 无 jti 无法占位，拒绝消费（与黑名单键语义一致）
            return false;
        }
        long ttl = remainingSeconds(refreshClaims) + BLACKLIST_TTL_SAFETY_SECONDS;
        try {
            Boolean acquired = redis.opsForValue()
                    .setIfAbsent(blacklistKey(jti), "1", Duration.ofSeconds(ttl));
            if (acquired == null) {
                // Redis 管道/事务等返回 null：占位结果未知，按不可用 fail-closed
                log.error("[Token] refresh 占位返回 null（结果未知，fail-closed）jti={}", jti);
                throw new BizException(ErrorCode.G5301);
            }
            return acquired;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("[Token] refresh 黑名单占位写失败（fail-closed）jti={}", jti, e);
            throw new BizException(ErrorCode.G5301);
        }
    }

    /**
     * 登出（A4）：作废当前 access jti，并按 pair 映射连带作废同会话 refresh jti。
     * 任一名单写失败 fail-closed（G5301）——登出必须确保旧 Token 失效。
     */
    public void logoutByAccessToken(Claims accessClaims) {
        String accessJti = accessClaims.getId();
        // 1) 先作废 access 本体（logout 主目标）
        blacklistJti(accessClaims);
        // 2) 连带作废同会话 refresh（防「登出后 refresh 仍可续期」绕过）
        String refreshJti = null;
        try {
            refreshJti = redis.opsForValue().get(pairKey(accessJti));
        } catch (Exception e) {
            log.warn("[Token] logout 读取 pair 映射失败（仅作废 access）: jti={}", accessJti, e);
        }
        if (refreshJti != null && !refreshJti.isBlank()) {
            long ttl = jwtTokenUtil.getRefreshTtlSeconds();
            try {
                redis.opsForValue().set(blacklistKey(refreshJti), "1", Duration.ofSeconds(ttl));
            } catch (Exception e) {
                log.error("[Token] logout 连带作废 refresh 失败，存在续期窗口，jti={}", refreshJti, e);
                throw new BizException(ErrorCode.G5301);
            }
        }
    }

    /** jti → 黑名单（TTL = Token 剩余有效期 + 余量；exp 缺失按 refresh TTL 兜底）。 */
    private void blacklistJti(Claims claims) {
        String jti = claims.getId();
        if (jti == null || jti.isBlank()) {
            return;
        }
        long ttl = remainingSeconds(claims) + BLACKLIST_TTL_SAFETY_SECONDS;
        try {
            redis.opsForValue().set(blacklistKey(jti), "1", Duration.ofSeconds(ttl));
        } catch (Exception e) {
            log.error("[Token] 黑名单写入失败（fail-closed）jti={}", jti, e);
            throw new BizException(ErrorCode.G5301);
        }
    }

    /** Token 剩余有效期秒数（已过期返回 0；exp 缺失按 refresh TTL 兜底）。 */
    private long remainingSeconds(Claims claims) {
        if (claims.getExpiration() == null) {
            return jwtTokenUtil.getRefreshTtlSeconds();
        }
        long remaining = (claims.getExpiration().getTime() - System.currentTimeMillis()) / 1000;
        return Math.max(remaining, 0);
    }

    private static String newJti() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 黑名单 key（与 gateway RedisTokenBlacklistChecker 完全一致，勿改）。 */
    private static String blacklistKey(String jti) {
        return KeyBuilder.build(KeyBuilder.SVC_USER, KeyBuilder.DOMAIN_AUTH, "blacklist:" + jti);
    }

    private static String pairKey(String accessJti) {
        return KeyBuilder.build(KeyBuilder.SVC_USER, KeyBuilder.DOMAIN_AUTH, "pair:" + accessJti);
    }
}
