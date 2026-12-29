package com.interviewlab.user.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * svc-user 业务配置（03 §7：真实值一律环境变量注入，仓库内零真实值）。
 *
 * <ul>
 *   <li>{@code register-enabled}：注册开关（03 §3.4 U2103 触发键 register.enabled；
 *       M1 以环境变量 {@code REGISTER_ENABLED} 注入，M6 svc-admin 落地 sys_config
 *       管理后由配置中心接管，见类注释演进位）；</li>
 *   <li>{@code wechat.mock-enabled}：微信 mock 扫码开关（compose 注入
 *       {@code WECHAT_MOCK_ENABLED}，03 §3.4 U2104）；</li>
 *   <li>{@code rate-limit}：注册/登录 IP 限流（03 §3.4 U5101，Redis 固定窗口，
 *       Redis 不可用时 fail-open 与网关黑名单同策略）。</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "v2.user")
public class UserServiceProperties {

    /** 注册功能开关（false → U2103 注册功能未开放）。 */
    private boolean registerEnabled = true;

    private final Wechat wechat = new Wechat();

    private final RateLimit rateLimit = new RateLimit();

    public boolean isRegisterEnabled() {
        return registerEnabled;
    }

    public void setRegisterEnabled(boolean registerEnabled) {
        this.registerEnabled = registerEnabled;
    }

    public Wechat getWechat() {
        return wechat;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    /** 微信 mock 扫码配置。 */
    public static class Wechat {

        /** mock 扫码登录开关（false → U2104 微信登录未开放）。 */
        private boolean mockEnabled = true;

        /** 二维码票据有效期秒数（到期后 status 返回 EXPIRED）。 */
        private long qrTtlSeconds = 300;

        /** CONFIRMED 后票据保留秒数（留给轮询端取走 token，取走即删）。 */
        private long confirmedTtlSeconds = 120;

        public boolean isMockEnabled() {
            return mockEnabled;
        }

        public void setMockEnabled(boolean mockEnabled) {
            this.mockEnabled = mockEnabled;
        }

        public long getQrTtlSeconds() {
            return qrTtlSeconds;
        }

        public void setQrTtlSeconds(long qrTtlSeconds) {
            this.qrTtlSeconds = qrTtlSeconds;
        }

        public long getConfirmedTtlSeconds() {
            return confirmedTtlSeconds;
        }

        public void setConfirmedTtlSeconds(long confirmedTtlSeconds) {
            this.confirmedTtlSeconds = confirmedTtlSeconds;
        }
    }

    /** 注册/登录 IP 限流（固定窗口）。 */
    public static class RateLimit {

        /** 限流开关（测试/排障可关）。 */
        private boolean enabled = true;

        /** 注册每分钟每 IP 上限。 */
        private int registerPerMinute = 10;

        /** 登录每分钟每 IP 上限。 */
        private int loginPerMinute = 20;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getRegisterPerMinute() {
            return registerPerMinute;
        }

        public void setRegisterPerMinute(int registerPerMinute) {
            this.registerPerMinute = registerPerMinute;
        }

        public int getLoginPerMinute() {
            return loginPerMinute;
        }

        public void setLoginPerMinute(int loginPerMinute) {
            this.loginPerMinute = loginPerMinute;
        }
    }
}
