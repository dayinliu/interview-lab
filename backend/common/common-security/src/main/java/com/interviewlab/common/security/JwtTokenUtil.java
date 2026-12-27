package com.interviewlab.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 双 Token 工具（02 §4，冻结）：HS256。
 *
 * <ul>
 *   <li>Access Token（2h）：claims {@code uid/uname/role/jti/iat/exp}；</li>
 *   <li>Refresh Token（7d）：仅 {@code uid/jti/type=refresh}，一次性（用后作废）。</li>
 * </ul>
 * 密钥经配置/构造注入，<b>严禁硬编码生产密钥</b>（03 §7）；
 * 长度不足 32 字节（256 位）时构造即抛出 IllegalArgumentException（fail-fast）。
 */
public class JwtTokenUtil {

    public static final String CLAIM_UID = "uid";
    public static final String CLAIM_UNAME = "uname";
    public static final String CLAIM_ROLE = "role";
    public static final String CLAIM_TYPE = "type";
    public static final String TYPE_REFRESH = "refresh";

    /** HS256 最低密钥长度（256 位）。 */
    public static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final long accessTtlSeconds;
    private final long refreshTtlSeconds;

    public JwtTokenUtil(String secret) {
        this(secret, 7200, 604800);
    }

    public JwtTokenUtil(String secret, long accessTtlSeconds, long refreshTtlSeconds) {
        byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "JWT 密钥长度不足 " + MIN_SECRET_BYTES + " 字节（当前 " + bytes.length
                            + "），拒绝构造（fail-fast）。请经环境变量 JWT_SECRET 注入足够长的密钥");
        }
        if (accessTtlSeconds <= 0 || refreshTtlSeconds <= 0) {
            throw new IllegalArgumentException(
                    "JWT TTL 必须为正数（access=" + accessTtlSeconds + ", refresh=" + refreshTtlSeconds
                            + "），拒绝构造（fail-fast）。过期 Token 场景请用 generateTokenWithTtl 构造");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.accessTtlSeconds = accessTtlSeconds;
        this.refreshTtlSeconds = refreshTtlSeconds;
    }

    /** Access Token（默认 2h）。 */
    public String generateAccessToken(long userId, String username, String role, String jti) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .id(jti)
                .claim(CLAIM_UID, userId)
                .claim(CLAIM_UNAME, username)
                .claim(CLAIM_ROLE, role)
                .issuedAt(new Date(now))
                .expiration(new Date(now + accessTtlSeconds * 1000))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /** Refresh Token（默认 7d，仅 uid/jti/type=refresh）。 */
    public String generateRefreshToken(long userId, String jti) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .id(jti)
                .claim(CLAIM_UID, userId)
                .claim(CLAIM_TYPE, TYPE_REFRESH)
                .issuedAt(new Date(now))
                .expiration(new Date(now + refreshTtlSeconds * 1000))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /** 按指定 TTL 签发（测试用：负数 TTL 可构造已过期 Token）。 */
    public String generateTokenWithTtl(long userId, String jti, String type, long ttlSeconds) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .id(jti)
                .claim(CLAIM_UID, userId)
                .claim(CLAIM_TYPE, type)
                .issuedAt(new Date(now))
                .expiration(new Date(now + ttlSeconds * 1000))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 验签并解析；签名非法/过期/格式错误抛出 JJWT 的 {@link io.jsonwebtoken.JwtException} 体系异常。
     */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /** 是否 Refresh Token（Access/Refresh 必须区分使用）。 */
    public boolean isRefreshToken(Claims claims) {
        return TYPE_REFRESH.equals(claims.get(CLAIM_TYPE, String.class));
    }

    /** claims → 用户身份。 */
    public UserPrincipal toPrincipal(Claims claims) {
        Number uid = (Number) claims.get(CLAIM_UID);
        return new UserPrincipal(
                uid != null ? uid.longValue() : null,
                claims.get(CLAIM_UNAME, String.class),
                claims.get(CLAIM_ROLE, String.class));
    }

    public long userIdOf(Claims claims) {
        Number uid = (Number) claims.get(CLAIM_UID);
        return uid != null ? uid.longValue() : -1L;
    }

    public String jtiOf(Claims claims) {
        return claims.getId();
    }

    public long getAccessTtlSeconds() {
        return accessTtlSeconds;
    }

    public long getRefreshTtlSeconds() {
        return refreshTtlSeconds;
    }
}
