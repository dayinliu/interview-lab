package com.interviewlab.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L1 必测（06 §2）：JWT 解析过期/篡改/Refresh 区分/短密钥拒绝（fail-fast）。
 */
class JwtTokenUtilTest {

    /** 仅测试用密钥（≥32 字节）；生产密钥一律经 JWT_SECRET 环境变量注入（03 §7）。 */
    private static final String TEST_SECRET = "unit-test-secret-0123456789abcdef-UNIT-TEST-ONLY";

    @Test
    void should_generate_and_parse_access_token_with_full_claims() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET);
        String token = util.generateAccessToken(1001L, "alice", "USER", "jti-a-001");

        Claims claims = util.parse(token);
        assertThat(util.userIdOf(claims)).isEqualTo(1001L);
        assertThat(claims.get(JwtTokenUtil.CLAIM_UNAME, String.class)).isEqualTo("alice");
        assertThat(claims.get(JwtTokenUtil.CLAIM_ROLE, String.class)).isEqualTo("USER");
        assertThat(claims.getId()).isEqualTo("jti-a-001");
        assertThat(util.isRefreshToken(claims)).isFalse();

        UserPrincipal principal = util.toPrincipal(claims);
        assertThat(principal.userId()).isEqualTo(1001L);
        assertThat(principal.username()).isEqualTo("alice");
        assertThat(principal.role()).isEqualTo("USER");
    }

    @Test
    void should_generate_refresh_token_with_type_marker_only() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET);
        String refresh = util.generateRefreshToken(1001L, "jti-r-001");

        Claims claims = util.parse(refresh);
        assertThat(util.isRefreshToken(claims)).isTrue();
        assertThat(util.userIdOf(claims)).isEqualTo(1001L);
        assertThat(claims.getId()).isEqualTo("jti-r-001");
        // Refresh 不携带身份 claims（02 §4：仅 uid/jti/type）
        assertThat(claims.get(JwtTokenUtil.CLAIM_ROLE)).isNull();
        assertThat(claims.get(JwtTokenUtil.CLAIM_UNAME)).isNull();
    }

    @Test
    void should_throw_expired_when_token_ttl_is_negative() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET);
        String expired = util.generateTokenWithTtl(1001L, "jti-exp", "access", -60);
        assertThatThrownBy(() -> util.parse(expired))
                .as("已过期 Token 必须抛出 ExpiredJwtException")
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void should_throw_signature_exception_when_signed_by_other_key() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET);
        JwtTokenUtil attacker = new JwtTokenUtil("attacker-secret-0123456789abcdef-XXYYZZQQ");
        String forged = attacker.generateAccessToken(1001L, "alice", "ADMIN", "jti-forged");
        assertThatThrownBy(() -> util.parse(forged))
                .as("非本系统密钥签发的 Token 必须验签失败")
                .isInstanceOf(SignatureException.class);
    }

    @Test
    void should_throw_jwt_exception_when_token_tampered() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET);
        String token = util.generateAccessToken(1001L, "alice", "USER", "jti-t");
        // 篡改 payload（第二个点分段之后追加无效字符）
        String tampered = token + "x";
        assertThatThrownBy(() -> util.parse(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    void should_reject_secret_shorter_than_32_bytes_at_construction() {
        assertThatThrownBy(() -> new JwtTokenUtil("short-secret"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32");
        assertThatThrownBy(() -> new JwtTokenUtil(null))
                .isInstanceOf(IllegalArgumentException.class);
        // 恰好 32 字节：允许
        assertThat(new JwtTokenUtil("0123456789abcdef0123456789abcdef")).isNotNull();
        // 31 字节：拒绝
        assertThatThrownBy(() -> new JwtTokenUtil("0123456789abcdef0123456789abcde"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_use_configurable_ttl_injected_from_properties() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET, 300, 900);
        assertThat(util.getAccessTtlSeconds()).isEqualTo(300);
        assertThat(util.getRefreshTtlSeconds()).isEqualTo(900);
    }

    /** rev-qual R1：构造期 TTL 必须 > 0（fail-fast），负 TTL 过期 Token 只能走 generateTokenWithTtl。 */
    @Test
    void should_reject_non_positive_ttl_at_construction() {
        assertThatThrownBy(() -> new JwtTokenUtil(TEST_SECRET, 0, 900))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TTL");
        assertThatThrownBy(() -> new JwtTokenUtil(TEST_SECRET, 300, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TTL");
        // generateTokenWithTtl 负 TTL 仍允许（测试构造过期 Token）
        assertThat(new JwtTokenUtil(TEST_SECRET).generateTokenWithTtl(1L, "jti", "access", -60)).isNotBlank();
    }
}
