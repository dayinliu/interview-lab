package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.redis.KeyBuilder;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.config.UserServiceProperties;
import com.interviewlab.user.dto.QrcodeVO;
import com.interviewlab.user.dto.UserBriefVO;
import com.interviewlab.user.dto.WechatConfirmVO;
import com.interviewlab.user.dto.WechatStatusVO;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.entity.UserLoginLog;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.mapper.UserLoginLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 微信扫码 mock 登录（05 §5.4.1 A8~A11）：票据生命周期 WAITING → CONFIRMED（一步确认，
 * 沿用 1.0 mock 语义）→ 取走即删；EXPIRED 为票据 TTL 过期后的查询态。
 *
 * <p>openid 绑定/自动注册沿用 1.0 实践（backend WeChatLoginService，只读参考）：
 * 首次扫码自动注册（随机密码防撞库，username 由 openid 摘要生成），同 openid 再次扫码
 * 登录同一账号。票据状态存 Redis {@code v2:user:auth:wxqr:{ticket}}（02 §9 db0）。</p>
 *
 * <p>mock 关闭时 A9/A11 报 U2104（03 §3.4）；A10 对已关闭票据自然返回 EXPIRED。</p>
 */
@Service
public class WechatMockService {

    private static final Logger log = LoggerFactory.getLogger(WechatMockService.class);

    /** mock 流程默认 openid（无真实微信服务器；同 openid 重复扫码登录同一账号）。 */
    public static final String DEFAULT_MOCK_OPENID = "v2-mock-openid";

    private final UserServiceProperties properties;
    private final SysUserMapper sysUserMapper;
    private final UserLoginLogMapper loginLogMapper;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public WechatMockService(UserServiceProperties properties, SysUserMapper sysUserMapper,
                             UserLoginLogMapper loginLogMapper, PasswordEncoder passwordEncoder,
                             TokenService tokenService, StringRedisTemplate redis) {
        this.properties = properties;
        this.sysUserMapper = sysUserMapper;
        this.loginLogMapper = loginLogMapper;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.redis = redis;
    }

    /** A8 配置查询：前端据此决定是否展示扫码入口。 */
    public boolean mockEnabled() {
        return properties.getWechat().isMockEnabled();
    }

    /** A9 生成二维码票据（mock 未开放 → U2104）。 */
    public QrcodeVO createQrcode() {
        requireMockEnabled();
        String ticket = UUID.randomUUID().toString().replace("-", "");
        try {
            redis.opsForValue().set(ticketKey(ticket), serialize(new QrState(WechatStatusVO.STATE_WAITING, null, null)),
                    Duration.ofSeconds(properties.getWechat().getQrTtlSeconds()));
        } catch (Exception e) {
            log.error("[WechatMock] 票据写入失败", e);
            throw new BizException(ErrorCode.G5301);
        }
        return new QrcodeVO(ticket, mockQrcodeContent(ticket), properties.getWechat().getQrTtlSeconds());
    }

    /**
     * A10 轮询状态：CONFIRMED 经 GETDEL（getAndDelete）原子取走 token+user（一次性）。
     * rev-qual R1：原 GET+DELETE 两步在并发轮询下可能双双取到 token；
     * GETDEL 单赢家语义——并发轮询恰一方取走，其余方读到 null 与过期同语义。
     */
    public WechatStatusVO status(String ticket) {
        QrState state = loadState(ticket);
        if (state == null) {
            return new WechatStatusVO(WechatStatusVO.STATE_EXPIRED, null, null);
        }
        if (!WechatStatusVO.STATE_CONFIRMED.equals(state.state())) {
            return new WechatStatusVO(state.state(), null, null);
        }
        String taken;
        try {
            taken = redis.opsForValue().getAndDelete(ticketKey(ticket));
        } catch (Exception e) {
            log.error("[WechatMock] CONFIRMED 票据原子取走失败 ticket={}", ticket, e);
            throw new BizException(ErrorCode.G5301);
        }
        if (taken == null) {
            // 已被并发轮询方取走（或读后瞬间过期）→ 与 EXPIRED 同语义
            return new WechatStatusVO(WechatStatusVO.STATE_EXPIRED, null, null);
        }
        QrState confirmed = deserialize(taken);
        return new WechatStatusVO(WechatStatusVO.STATE_CONFIRMED, confirmed.token(), confirmed.user());
    }

    /** A11 mock 确认（模拟「扫码+授权」一步到位）：幂等，已 CONFIRMED 直接返回。 */
    public WechatConfirmVO mockConfirm(String ticket) {
        requireMockEnabled();
        QrState state = loadState(ticket);
        if (state == null) {
            throw new BizException(ErrorCode.G0101, "二维码已过期，请刷新后重试");
        }
        if (!WechatStatusVO.STATE_CONFIRMED.equals(state.state())) {
            SysUser user = bindOrLogin(DEFAULT_MOCK_OPENID);
            String token = tokenService.issueAccessToken(user);
            QrState confirmed = new QrState(WechatStatusVO.STATE_CONFIRMED, token, AuthService.toBrief(user));
            try {
                redis.opsForValue().set(ticketKey(ticket), serialize(confirmed),
                        Duration.ofSeconds(properties.getWechat().getConfirmedTtlSeconds()));
            } catch (Exception e) {
                log.error("[WechatMock] CONFIRMED 状态写入失败 ticket={}", ticket, e);
                throw new BizException(ErrorCode.G5301);
            }
            log.info("[WechatMock] ticket={} 确认登录 userId={}", ticket, user.getId());
        }
        return new WechatConfirmVO(WechatStatusVO.STATE_CONFIRMED);
    }

    private void requireMockEnabled() {
        if (!properties.getWechat().isMockEnabled()) {
            throw new BizException(ErrorCode.U2104);
        }
    }

    private QrState loadState(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            throw new BizException(ErrorCode.G0101, "缺少票据参数");
        }
        try {
            String json = redis.opsForValue().get(ticketKey(ticket));
            return json == null ? null : deserialize(json);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("[WechatMock] 票据状态读取失败", e);
            throw new BizException(ErrorCode.G5301);
        }
    }

    /**
     * openid 绑定/自动注册 + 登录态更新（沿用 1.0 语义：禁用账号 U2102，
     * 随机密码防空口令撞库，用户名冲突换后缀重试，openid 并发绑定由 uk_wx_openid 兜底）。
     */
    private SysUser bindOrLogin(String openid) {
        SysUser user = sysUserMapper.selectOne(new LambdaQueryWrapper<SysUser>().eq(SysUser::getWxOpenid, openid));
        if (user == null) {
            user = registerWeChatUser(openid);
        }
        if (!user.isEnabled()) {
            writeLoginLog(user.getId(), "WECHAT_MOCK", 0);
            throw new BizException(ErrorCode.U2102);
        }
        user.setLastLoginAt(LocalDateTime.now());
        // 目标列更新（仅 last_login_at）：不整行回写，防覆盖并发头像等列（并发一致性防线）
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getLastLoginAt, user.getLastLoginAt()));
        writeLoginLog(user.getId(), "WECHAT_MOCK", 1);
        return user;
    }

    private SysUser registerWeChatUser(String openid) {
        SysUser user = new SysUser();
        user.setWxOpenid(openid);
        // 随机密码：微信登录不校验密码，防止空密码被撞库；忘记密码可走管理端 A15 重置
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setNickname("微信用户" + tail(openid, 4));
        user.setRole("USER");
        user.setStatus(1);
        for (int attempt = 0; attempt < 3; attempt++) {
            user.setUsername(mockUsername(openid, attempt));
            try {
                sysUserMapper.insert(user);
                return user;
            } catch (DuplicateKeyException e) {
                SysUser concurrent = sysUserMapper.selectOne(
                        new LambdaQueryWrapper<SysUser>().eq(SysUser::getWxOpenid, openid));
                if (concurrent != null) {
                    // 并发下同 openid 已被绑定：使用已有账号（与 uk_wx_openid 唯一键语义一致）
                    return concurrent;
                }
                // 用户名撞车：换后缀重试
            }
        }
        throw new BizException(ErrorCode.G9901);
    }

    /** mock 用户名：openid SHA-256 摘要前 16 位；撞车后缩短前缀并追加尝试序号。 */
    private String mockUsername(String openid, int attempt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String hex = HexFormat.of().formatHex(digest.digest(openid.getBytes(StandardCharsets.UTF_8)));
            return attempt == 0 ? "wx_" + hex.substring(0, 16) : "wx_" + hex.substring(0, 8) + attempt;
        } catch (Exception e) {
            return "wx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
    }

    private static String tail(String value, int n) {
        return value.length() <= n ? value : value.substring(value.length() - n);
    }

    private void writeLoginLog(long userId, String loginType, int success) {
        UserLoginLog entry = new UserLoginLog();
        entry.setUserId(userId);
        entry.setLoginType(loginType);
        entry.setSuccess(success);
        loginLogMapper.insert(entry);
    }

    /** mock 二维码内容（无真实微信服务器，仅本地闭环展示用）。 */
    private static String mockQrcodeContent(String ticket) {
        return "v2mock://wechat/qr/" + ticket;
    }

    private static String ticketKey(String ticket) {
        return KeyBuilder.build(KeyBuilder.SVC_USER, KeyBuilder.DOMAIN_AUTH, "wxqr:" + ticket);
    }

    private String serialize(QrState state) {
        try {
            return objectMapper.writeValueAsString(state);
        } catch (Exception e) {
            throw new IllegalStateException("票据状态序列化失败", e);
        }
    }

    private QrState deserialize(String json) {
        try {
            return objectMapper.readValue(json, QrState.class);
        } catch (Exception e) {
            throw new IllegalStateException("票据状态反序列化失败", e);
        }
    }

    /** 票据状态（Redis JSON 值）。 */
    record QrState(String state, String token, UserBriefVO user) {
    }
}
