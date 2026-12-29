package com.interviewlab.user.service;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.config.UserServiceProperties;
import com.interviewlab.user.dto.QrcodeVO;
import com.interviewlab.user.dto.WechatConfirmVO;
import com.interviewlab.user.dto.WechatStatusVO;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.mapper.UserLoginLogMapper;
import com.interviewlab.user.support.LambdaTableInfoSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * 微信 mock 扫码（A8~A11）：开关 U2104、票据状态机 WAITING→CONFIRMED→取走即删/EXPIRED。
 */
class WechatMockServiceTest {

    @BeforeAll
    static void initLambdaColumnCache() {
        LambdaTableInfoSupport.initUserEntities();
    }

    private SysUserMapper sysUserMapper;
    private UserLoginLogMapper loginLogMapper;
    private PasswordEncoder passwordEncoder;
    private TokenService tokenService;
    private UserServiceProperties properties;
    private WechatMockService service;
    private FakeRedis redis;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        sysUserMapper = Mockito.mock(SysUserMapper.class);
        loginLogMapper = Mockito.mock(UserLoginLogMapper.class);
        passwordEncoder = Mockito.mock(PasswordEncoder.class);
        StringRedisTemplate template = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        redis = new FakeRedis();
        given(template.opsForValue()).willReturn(valueOps);
        given(valueOps.get(anyString())).willAnswer(inv -> redis.get(inv.getArgument(0)));
        // GETDEL 原子取走（rev-qual R1：CONFIRMED 票据单赢家语义）
        given(valueOps.getAndDelete(anyString())).willAnswer(inv -> redis.getAndDelete(inv.getArgument(0)));
        Mockito.doAnswer(inv -> {
            redis.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(java.time.Duration.class));
        Mockito.doAnswer(inv -> {
            redis.remove(inv.getArgument(0));
            return null;
        }).when(template).delete(anyString());

        properties = new UserServiceProperties();
        // TokenService 纯 mock（签发断言仅关注被调用与返回值，真实行为归 TokenServiceTest）
        tokenService = Mockito.mock(TokenService.class);
        given(tokenService.issueAccessToken(any(SysUser.class))).willReturn("wx-access");
        service = new WechatMockService(properties, sysUserMapper, loginLogMapper,
                passwordEncoder, tokenService, template);
    }

    @Test
    void should_reject_qrcode_and_confirm_when_mock_disabled_u2104() {
        properties.getWechat().setMockEnabled(false);
        assertThatThrownBy(() -> service.createQrcode())
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2104));
        assertThatThrownBy(() -> service.mockConfirm("any-ticket"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2104));
        // A8 配置如实返回关闭态
        assertThat(service.mockEnabled()).isFalse();
    }

    @Test
    void should_full_flow_waiting_confirmed_pickup_then_expired() {
        properties.getWechat().setMockEnabled(true);
        given(sysUserMapper.selectOne(any())).willReturn(null);
        given(passwordEncoder.encode(anyString())).willReturn("$2a$10$random");
        given(sysUserMapper.insert(any(SysUser.class))).willAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(9L);
            return 1;
        });

        QrcodeVO qr = service.createQrcode();
        assertThat(qr.ticket()).isNotBlank();
        assertThat(qr.expireInSeconds()).isEqualTo(300L);

        // WAITING
        WechatStatusVO waiting = service.status(qr.ticket());
        assertThat(waiting.state()).isEqualTo(WechatStatusVO.STATE_WAITING);
        assertThat(waiting.token()).isNull();

        // CONFIRM（mock 默认 openid，自动注册）
        WechatConfirmVO confirm = service.mockConfirm(qr.ticket());
        assertThat(confirm.state()).isEqualTo(WechatStatusVO.STATE_CONFIRMED);

        // 幂等重复确认
        assertThat(service.mockConfirm(qr.ticket()).state()).isEqualTo(WechatStatusVO.STATE_CONFIRMED);

        // 取走（一次性）→ 之后再查 EXPIRED
        WechatStatusVO picked = service.status(qr.ticket());
        assertThat(picked.state()).isEqualTo(WechatStatusVO.STATE_CONFIRMED);
        assertThat(picked.token()).isNotBlank();
        assertThat(picked.user().id()).isEqualTo(9L);
        assertThat(service.status(qr.ticket()).state()).isEqualTo(WechatStatusVO.STATE_EXPIRED);
    }

    @Test
    void should_confirm_reject_expired_ticket_g0101() {
        properties.getWechat().setMockEnabled(true);
        assertThatThrownBy(() -> service.mockConfirm("missing-ticket"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
    }

    @Test
    void should_confirm_rebind_existing_openid_account() {
        properties.getWechat().setMockEnabled(true);
        SysUser existing = new SysUser();
        existing.setId(11L);
        existing.setWxOpenid(WechatMockService.DEFAULT_MOCK_OPENID);
        existing.setUsername("wx_abc");
        existing.setStatus(1);
        existing.setRole("USER");
        given(sysUserMapper.selectOne(any())).willReturn(existing);

        QrcodeVO qr = service.createQrcode();
        assertThat(service.mockConfirm(qr.ticket()).state()).isEqualTo(WechatStatusVO.STATE_CONFIRMED);
        assertThat(service.status(qr.ticket()).user().id()).isEqualTo(11L);
    }

    @Test
    void should_confirm_reject_disabled_bound_user_u2102() {
        properties.getWechat().setMockEnabled(true);
        SysUser disabled = new SysUser();
        disabled.setId(12L);
        disabled.setWxOpenid(WechatMockService.DEFAULT_MOCK_OPENID);
        disabled.setStatus(0);
        given(sysUserMapper.selectOne(any())).willReturn(disabled);

        QrcodeVO qr = service.createQrcode();
        assertThatThrownBy(() -> service.mockConfirm(qr.ticket()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
    }

    @Test
    void should_status_concurrent_double_take_single_winner() throws Exception {
        // rev-qual R1：两轮询方并发取走同一 CONFIRMED 票据——GETDEL 原子性下
        // 恰一方拿到 CONFIRMED（token+user），另一方读到 null 与 EXPIRED 同语义
        properties.getWechat().setMockEnabled(true);
        given(sysUserMapper.selectOne(any())).willReturn(null);
        given(passwordEncoder.encode(anyString())).willReturn("$2a$10$random");
        given(sysUserMapper.insert(any(SysUser.class))).willAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(21L);
            return 1;
        });
        QrcodeVO qr = service.createQrcode();
        assertThat(service.mockConfirm(qr.ticket()).state()).isEqualTo(WechatStatusVO.STATE_CONFIRMED);

        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var f1 = pool.submit(() -> {
                start.await();
                return service.status(qr.ticket());
            });
            var f2 = pool.submit(() -> {
                start.await();
                return service.status(qr.ticket());
            });
            start.countDown();
            WechatStatusVO r1 = f1.get();
            WechatStatusVO r2 = f2.get();
            int confirmed = (WechatStatusVO.STATE_CONFIRMED.equals(r1.state()) ? 1 : 0)
                    + (WechatStatusVO.STATE_CONFIRMED.equals(r2.state()) ? 1 : 0);
            int expired = (WechatStatusVO.STATE_EXPIRED.equals(r1.state()) ? 1 : 0)
                    + (WechatStatusVO.STATE_EXPIRED.equals(r2.state()) ? 1 : 0);
            assertThat(confirmed).as("并发双取走：恰一方取走 CONFIRMED").isEqualTo(1);
            assertThat(expired).as("另一方与过期同语义 EXPIRED").isEqualTo(1);
            WechatStatusVO winner = WechatStatusVO.STATE_CONFIRMED.equals(r1.state()) ? r1 : r2;
            assertThat(winner.token()).as("胜者携带 token").isNotBlank();
            assertThat(winner.user()).as("胜者携带 user").isNotNull();
        } finally {
            pool.shutdownNow();
        }
    }

    /** 进程内假 Redis（票据状态机断言用）。 */
    static class FakeRedis {
        private final ConcurrentHashMap<String, String> data = new ConcurrentHashMap<>();

        String get(String key) {
            return data.get(key);
        }

        /** 原子取走：remove 返回旧值，与 Redis GETDEL 单赢家语义一致。 */
        String getAndDelete(String key) {
            return data.remove(key);
        }

        void put(String key, String value) {
            data.put(key, value);
        }

        void remove(String key) {
            data.remove(key);
        }
    }
}
