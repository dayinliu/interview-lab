package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.interviewlab.common.security.JwtTokenUtil;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.config.UserServiceProperties;
import com.interviewlab.user.dto.LoginReq;
import com.interviewlab.user.dto.LoginVO;
import com.interviewlab.user.dto.RefreshVO;
import com.interviewlab.user.dto.RegisterReq;
import com.interviewlab.user.dto.UserBriefVO;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.entity.UserLoginLog;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.mapper.UserLoginLogMapper;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 账号认证服务（05 §5.4.1 A1~A4）：
 * 注册（开关 U2103 → 策略 U1101/U1102 → 重名 U4101；IP+username 双维度限流 U5101），
 * 账密登录（限流 U5101 → 凭证 U2101 防枚举含防时序探测、禁用 U2102），
 * 双 Token 刷新（G0201，SET NX 原子一次性消费）、退出（jti 黑名单）。
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** 未知用户失败登录的 user_login_log.user_id 哨兵值（DDL NOT NULL）。 */
    public static final long UNKNOWN_USER_ID = 0L;

    /**
     * 结构合法的常量假 BCrypt 哈希（明文任意）：用户不存在时对其跑一次同代价比对，
     * 使「用户不存在」与「密码错误」耗时一致，防时序侧信道枚举用户名（rev-style 快改）。
     */
    static final String DUMMY_BCRYPT_HASH = "$2a$10$dXJ3SW6G7P50lGmMkkmwe.20cQQubK3.HZWzG3YB1tlRy.fqvM/BG";

    private final SysUserMapper sysUserMapper;
    private final UserLoginLogMapper loginLogMapper;
    private final PasswordEncoder passwordEncoder;
    private final AccountPolicy accountPolicy;
    private final AuthRateLimiter rateLimiter;
    private final TokenService tokenService;
    private final JwtTokenUtil jwtTokenUtil;
    private final UserServiceProperties properties;

    public AuthService(SysUserMapper sysUserMapper, UserLoginLogMapper loginLogMapper,
                       PasswordEncoder passwordEncoder, AccountPolicy accountPolicy,
                       AuthRateLimiter rateLimiter, TokenService tokenService,
                       JwtTokenUtil jwtTokenUtil, UserServiceProperties properties) {
        this.sysUserMapper = sysUserMapper;
        this.loginLogMapper = loginLogMapper;
        this.passwordEncoder = passwordEncoder;
        this.accountPolicy = accountPolicy;
        this.rateLimiter = rateLimiter;
        this.tokenService = tokenService;
        this.jwtTokenUtil = jwtTokenUtil;
        this.properties = properties;
    }

    /**
     * A1 注册：限流（U5101，rev-arch R1 F-ARCH-02a 补接线）→ 开关（U2103）→ 策略校验
     * → 重名 → 落库；并发重名由 uk_username 兜底 U4101。
     */
    public Long register(RegisterReq req, String ip) {
        if (!rateLimiter.tryAcquire(AuthRateLimiter.ACTION_REGISTER, ip, req.username())) {
            log.warn("[Register] 注册限流触发 ip={}", ip);
            throw new BizException(ErrorCode.U5101);
        }
        if (!properties.isRegisterEnabled()) {
            throw new BizException(ErrorCode.U2103);
        }
        accountPolicy.checkForRegister(req.username(), req.password());
        if (sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, req.username())) > 0) {
            throw new BizException(ErrorCode.U4101);
        }
        SysUser user = new SysUser();
        user.setUsername(req.username());
        user.setPassword(passwordEncoder.encode(req.password()));
        user.setNickname(isBlank(req.nickname()) ? req.username() : req.nickname().trim());
        user.setRole("USER");
        user.setStatus(1);
        try {
            sysUserMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.U4101);
        }
        log.info("[Register] userId={} 注册成功", user.getId());
        return user.getId();
    }

    /** A2 账密登录：限流（IP+username 双维度）→ 凭证比对（防枚举+防时序）→ 禁用判定 → 双 Token → 审计。 */
    public LoginVO login(LoginReq req, String ip, String userAgent) {
        if (!rateLimiter.tryAcquire(AuthRateLimiter.ACTION_LOGIN, ip, req.username())) {
            log.warn("[Login] 限流触发 ip={}", ip);
            throw new BizException(ErrorCode.U5101);
        }
        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, req.username()));
        if (user == null) {
            // 防时序枚举：对常量假哈希跑一次同代价比对，忽略结果
            passwordEncoder.matches(req.password() == null ? "" : req.password(), DUMMY_BCRYPT_HASH);
            writeLoginLog(UNKNOWN_USER_ID, "PASSWORD", 0, ip, userAgent);
            throw new BizException(ErrorCode.U2101);
        }
        if (isBlank(req.password()) || !passwordEncoder.matches(req.password(), user.getPassword())) {
            writeLoginLog(user.getId(), "PASSWORD", 0, ip, userAgent);
            throw new BizException(ErrorCode.U2101);
        }
        if (!user.isEnabled()) {
            writeLoginLog(user.getId(), "PASSWORD", 0, ip, userAgent);
            throw new BizException(ErrorCode.U2102);
        }
        user.setLastLoginAt(LocalDateTime.now());
        // 目标列更新（仅 last_login_at）：登录时间写不整行回写，防覆盖并发头像等列（并发一致性防线）
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getLastLoginAt, user.getLastLoginAt()));
        TokenService.TokenPair pair = tokenService.issuePair(user);
        writeLoginLog(user.getId(), "PASSWORD", 1, ip, userAgent);
        log.info("[Login] userId={} 账密登录成功", user.getId());
        return new LoginVO(pair.accessToken(), pair.refreshToken(), pair.expiresIn(), toBrief(user));
    }

    /**
     * A3 刷新（Bearer refresh）：解析 → <b>SET NX 原子一次性消费</b>（重放 G0201，
     * rev-arch R1 F-ARCH-05a：消除 check-then-act 并发重放窗口）→ 用户状态 → 新 access。
     * 契约仅返回 accessToken/expiresIn（refresh 用后作废不轮换，06 §2「refresh 轮换一次性」）。
     */
    public RefreshVO refresh(String authorization) {
        Claims claims = tokenService.parseBearer(authorization);
        if (!jwtTokenUtil.isRefreshToken(claims)) {
            // access Token 冒充 refresh
            throw new BizException(ErrorCode.G0201);
        }
        if (!tokenService.consumeRefresh(claims)) {
            // refresh 无效/已用（原子占位失败 = 重放或无 jti），同码 G0201（05 A3）
            throw new BizException(ErrorCode.G0201);
        }
        SysUser user = sysUserMapper.selectById(jwtTokenUtil.userIdOf(claims));
        if (user == null) {
            throw new BizException(ErrorCode.G0201);
        }
        if (!user.isEnabled()) {
            // 禁用账号不发放新 access（U2102 与登录禁用语义一致）
            throw new BizException(ErrorCode.U2102);
        }
        return new RefreshVO(tokenService.issueAccessToken(user), jwtTokenUtil.getAccessTtlSeconds());
    }

    /** A4 退出：access jti + 同会话 refresh jti 落黑名单（gateway 读取后 401）。 */
    public void logout(String authorization) {
        Claims claims = tokenService.parseBearer(authorization);
        tokenService.logoutByAccessToken(claims);
        log.info("[Logout] userId={} 退出登录，jti 已入黑名单", jwtTokenUtil.userIdOf(claims));
    }

    private void writeLoginLog(long userId, String loginType, int success, String ip, String userAgent) {
        UserLoginLog entry = new UserLoginLog();
        entry.setUserId(userId);
        entry.setLoginType(loginType);
        entry.setSuccess(success);
        entry.setIp(ip);
        entry.setUserAgent(truncate(userAgent, 200));
        loginLogMapper.insert(entry);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** UserBriefVO 映射（A2/A10 user 字段）。 */
    public static UserBriefVO toBrief(SysUser user) {
        return new UserBriefVO(user.getId(), user.getUsername(), user.getNickname(), user.getRole(), user.getAvatar());
    }
}
