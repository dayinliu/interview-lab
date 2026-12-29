package com.interviewlab.user.service;

import com.interviewlab.common.security.JwtTokenUtil;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.config.UserServiceProperties;
import com.interviewlab.user.dto.LoginReq;
import com.interviewlab.user.dto.LoginVO;
import com.interviewlab.user.dto.RefreshVO;
import com.interviewlab.user.dto.RegisterReq;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.mapper.UserLoginLogMapper;
import com.interviewlab.user.support.LambdaTableInfoSupport;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 认证服务（06 §2 必测：注册校验边界、BCrypt 校验、refresh 一次性；03 §3.4 错误码逐项）。
 */
class AuthServiceTest {

    @BeforeAll
    static void initLambdaColumnCache() {
        LambdaTableInfoSupport.initUserEntities();
    }

    private static final String SECRET = "unit-test-secret-0123456789abcdef-UNIT-TEST-ONLY";

    private SysUserMapper sysUserMapper;
    private UserLoginLogMapper loginLogMapper;
    private PasswordEncoder passwordEncoder;
    private AuthRateLimiter rateLimiter;
    private TokenService tokenService;
    private JwtTokenUtil jwt;
    private UserServiceProperties properties;
    private AuthService authService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        sysUserMapper = Mockito.mock(SysUserMapper.class);
        loginLogMapper = Mockito.mock(UserLoginLogMapper.class);
        passwordEncoder = Mockito.mock(PasswordEncoder.class);
        rateLimiter = Mockito.mock(AuthRateLimiter.class);
        jwt = new JwtTokenUtil(SECRET);
        // TokenService 用纯 mock（真实行为归 TokenServiceTest 专测，避免 spy 在
        // given() 桩定阶段触发真实方法调用的经典陷阱）；parseBearer 桥接真实 JwtTokenUtil
        tokenService = Mockito.mock(TokenService.class);
        given(tokenService.parseBearer(anyString())).willAnswer(inv -> {
            String authorization = inv.getArgument(0);
            return authorization != null && authorization.startsWith("Bearer ")
                    ? jwt.parse(authorization.substring("Bearer ".length()).trim())
                    : null;
        });
        properties = new UserServiceProperties();
        authService = new AuthService(sysUserMapper, loginLogMapper, passwordEncoder,
                new AccountPolicy(), rateLimiter, tokenService, jwt, properties);
        given(rateLimiter.tryAcquire(anyString(), anyString(), anyString())).willReturn(true);
    }

    // ---- A1 注册 ----

    @Test
    void should_register_insert_user_and_return_id() {
        given(sysUserMapper.selectCount(any())).willReturn(0L);
        given(passwordEncoder.encode("passw0rd")).willReturn("$2a$10$encoded");
        willAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            u.setId(100L);
            return 1;
        }).given(sysUserMapper).insert(any(SysUser.class));

        Long userId = authService.register(new RegisterReq("alice", "passw0rd", " 爱丽丝 "), "ip");

        assertThat(userId).isEqualTo(100L);
        verify(sysUserMapper).insert(any(SysUser.class));
    }

    @Test
    void should_reject_register_when_disabled_u2103() {
        properties.setRegisterEnabled(false);
        assertThatThrownBy(() -> authService.register(new RegisterReq("alice", "passw0rd", null), "ip"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2103));
        verify(sysUserMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void should_reject_register_duplicate_u4101() {
        given(sysUserMapper.selectCount(any())).willReturn(1L);
        assertThatThrownBy(() -> authService.register(new RegisterReq("alice", "passw0rd", null), "ip"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U4101));
    }

    @Test
    void should_reject_register_duplicate_race_u4101() {
        // 预检通过但并发插入撞唯一键 → U4101（1.0 已知问题 #8 的 v2 兜底）
        given(sysUserMapper.selectCount(any())).willReturn(0L);
        given(sysUserMapper.insert(any(SysUser.class))).willThrow(new DuplicateKeyException("uk_username"));
        assertThatThrownBy(() -> authService.register(new RegisterReq("alice", "passw0rd", null), "ip"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U4101));
    }

    @Test
    void should_reject_register_bad_format_u1101_or_weak_u1102() {
        given(sysUserMapper.selectCount(any())).willReturn(0L);
        assertThatThrownBy(() -> authService.register(new RegisterReq("ab", "passw0rd", null), "ip"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1101));
        assertThatThrownBy(() -> authService.register(new RegisterReq("alice", "1234567", null), "ip"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
    }

    // ---- A2 登录 ----

    @Test
    void should_login_issue_pair_and_update_last_login() {
        SysUser user = activeUser();
        given(sysUserMapper.selectOne(any())).willReturn(user);
        given(passwordEncoder.matches("passw0rd", "$2a$10$hash")).willReturn(true);
        given(tokenService.issuePair(any(SysUser.class))).willReturn(
                new TokenService.TokenPair("access-token", "refresh-token", 7200L, "aj", "rj"));

        LoginVO vo = authService.login(new LoginReq("alice", "passw0rd"), "127.0.0.1", "UA");

        assertThat(vo.accessToken()).isEqualTo("access-token");
        assertThat(vo.refreshToken()).isEqualTo("refresh-token");
        assertThat(vo.expiresIn()).isEqualTo(7200L);
        assertThat(vo.user().id()).isEqualTo(7L);
        assertThat(vo.user().username()).isEqualTo("alice");
        assertThat(user.getLastLoginAt()).isNotNull();
        verify(loginLogMapper).insert(Mockito.<com.interviewlab.user.entity.UserLoginLog>argThat(log ->
                log.getSuccess() == 1 && "PASSWORD".equals(log.getLoginType()) && log.getUserId() == 7L));
    }

    @Test
    void should_reject_login_bad_credentials_u2101_without_enumeration() {
        // 用户不存在与密码错误同码 U2101（防枚举）
        given(sysUserMapper.selectOne(any())).willReturn(null);
        assertThatThrownBy(() -> authService.login(new LoginReq("ghost", "x1"), "ip", "UA"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2101));

        SysUser user = activeUser();
        given(sysUserMapper.selectOne(any())).willReturn(user);
        given(passwordEncoder.matches("wrong", "$2a$10$hash")).willReturn(false);
        assertThatThrownBy(() -> authService.login(new LoginReq("alice", "wrong"), "ip", "UA"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2101));
        verify(loginLogMapper, Mockito.atLeastOnce())
                .insert(Mockito.<com.interviewlab.user.entity.UserLoginLog>argThat(log -> log.getSuccess() == 0));
    }

    @Test
    void should_reject_login_disabled_u2102() {
        SysUser user = activeUser();
        user.setStatus(0);
        given(sysUserMapper.selectOne(any())).willReturn(user);
        given(passwordEncoder.matches("passw0rd", "$2a$10$hash")).willReturn(true);
        assertThatThrownBy(() -> authService.login(new LoginReq("alice", "passw0rd"), "ip", "UA"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
    }

    @Test
    void should_reject_login_when_rate_limited_u5101() {
        given(rateLimiter.tryAcquire(eq(AuthRateLimiter.ACTION_LOGIN), eq("1.2.3.4"), eq("alice"))).willReturn(false);
        assertThatThrownBy(() -> authService.login(new LoginReq("alice", "passw0rd"), "1.2.3.4", "UA"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U5101));
        verify(sysUserMapper, never()).selectOne(any());
    }

    // ---- A1 注册限流接线（rev-arch R1 F-ARCH-02a） ----

    @Test
    void should_reject_register_when_rate_limited_u5101_before_any_query() {
        // 限流第一道闸：IP 维度超限 → U5101，且不再触达策略校验/查重/落库
        given(rateLimiter.tryAcquire(eq(AuthRateLimiter.ACTION_REGISTER), eq("2.2.2.2"), eq("alice")))
                .willReturn(false);
        assertThatThrownBy(() -> authService.register(new RegisterReq("alice", "passw0rd", null), "2.2.2.2"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U5101));
        verify(sysUserMapper, never()).selectCount(any());
        verify(sysUserMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void should_rate_limit_register_with_ip_and_username_dimensions() {
        // 双维度双保险（rev-sec F1）：register 动作同时按 ip 与 username 计数
        given(sysUserMapper.selectCount(any())).willReturn(0L);
        given(passwordEncoder.encode(anyString())).willReturn("$2a$10$encoded");
        willAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            u.setId(101L);
            return 1;
        }).given(sysUserMapper).insert(any(SysUser.class));
        authService.register(new RegisterReq("alice", "passw0rd", null), "2.2.2.2");
        authService.register(new RegisterReq("bobby", "passw0rd", null), "2.2.2.2");

        verify(rateLimiter).tryAcquire(eq(AuthRateLimiter.ACTION_REGISTER), eq("2.2.2.2"), eq("alice"));
        verify(rateLimiter).tryAcquire(eq(AuthRateLimiter.ACTION_REGISTER), eq("2.2.2.2"), eq("bobby"));
    }

    // ---- 登录防时序枚举（rev-style 快改） ----

    @Test
    void dummy_bcrypt_hash_must_be_structurally_valid_so_matches_runs_full_cost() {
        // 常量假哈希若结构非法，matches 会抛异常或秒回 → 防时序枚举失效；此测试钉住其有效性
        org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder =
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();
        assertThatCode(() -> assertThat(encoder.matches("any-guess", AuthService.DUMMY_BCRYPT_HASH)).isFalse())
                .doesNotThrowAnyException();
    }

    @Test
    void should_run_dummy_match_for_unknown_user_to_equalize_timing() {
        // 用户不存在：仍对常量假哈希跑一次同代价比对（防时序侧信道枚举用户名）
        given(sysUserMapper.selectOne(any())).willReturn(null);
        assertThatThrownBy(() -> authService.login(new LoginReq("ghost", "whatever"), "ip", "UA"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2101));
        verify(passwordEncoder).matches(eq("whatever"), eq(AuthService.DUMMY_BCRYPT_HASH));
    }

    // ---- A3 刷新 ----

    @Test
    void should_refresh_issue_new_access_and_consume_refresh_once() {
        String refreshToken = jwt.generateRefreshToken(7L, "r-usable");
        SysUser user = activeUser();
        given(sysUserMapper.selectById(7L)).willReturn(user);
        given(tokenService.consumeRefresh(any(Claims.class))).willReturn(true);
        given(tokenService.issueAccessToken(any(SysUser.class))).willReturn("new-access");

        RefreshVO vo = authService.refresh("Bearer " + refreshToken);

        assertThat(vo.accessToken()).isEqualTo("new-access");
        assertThat(vo.expiresIn()).isEqualTo(7200L);
        verify(tokenService).consumeRefresh(any(Claims.class));
    }

    @Test
    void should_reject_refresh_when_replay_or_not_refresh_type() {
        // 重放（原子占位失败 consumeRefresh=false → G0201；rev-arch R1 F-ARCH-05a）
        String refreshToken = jwt.generateRefreshToken(7L, "r-used");
        given(tokenService.consumeRefresh(any(Claims.class))).willReturn(false);
        assertThatThrownBy(() -> authService.refresh("Bearer " + refreshToken))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0201));

        // access 冒充 refresh（类型检查在消费之前，consumeRefresh 不得新增触达——
        // 全方法累计仍为重放路径的那一次）
        String accessToken = jwt.generateAccessToken(7L, "a-x", "USER", "a-jti");
        assertThatThrownBy(() -> authService.refresh("Bearer " + accessToken))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0201));
        verify(tokenService, Mockito.times(1)).consumeRefresh(any(Claims.class));
    }

    @Test
    void should_reject_refresh_when_user_missing_or_disabled() {
        given(tokenService.consumeRefresh(any(Claims.class))).willReturn(true);
        String refreshToken = jwt.generateRefreshToken(9L, "r-9");
        given(sysUserMapper.selectById(9L)).willReturn(null);
        assertThatThrownBy(() -> authService.refresh("Bearer " + refreshToken))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0201));

        SysUser disabled = activeUser();
        disabled.setId(7L);
        disabled.setStatus(0);
        String r7 = jwt.generateRefreshToken(7L, "r-7");
        given(sysUserMapper.selectById(7L)).willReturn(disabled);
        assertThatThrownBy(() -> authService.refresh("Bearer " + r7))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
    }

    // ---- A4 登出 ----

    @Test
    void should_logout_delegate_to_token_service() {
        String accessToken = jwt.generateAccessToken(7L, "alice", "USER", "a-out");
        authService.logout("Bearer " + accessToken);
        verify(tokenService).logoutByAccessToken(any(Claims.class));
    }

    private SysUser activeUser() {
        SysUser user = new SysUser();
        user.setId(7L);
        user.setUsername("alice");
        user.setNickname("Alice");
        user.setRole("USER");
        user.setStatus(1);
        user.setPassword("$2a$10$hash");
        user.setAvatar(null);
        user.setCreatedAt(LocalDateTime.now().minusDays(1));
        return user;
    }
}
