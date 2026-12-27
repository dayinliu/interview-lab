package com.interviewlab.common.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 配置。密钥只经环境变量 {@code JWT_SECRET} 注入（03 §7 凭据红线），
 * 仓库内零真实值；长度不足 32 字节时构造 {@link JwtTokenUtil} 即 fail-fast。
 */
@ConfigurationProperties(prefix = "lab.security.jwt")
public class JwtProperties {

    /** HS256 共享密钥（仅注入 gateway 与 svc-user，02 §4）。 */
    private String secret;

    /** Access Token 有效期秒数（冻结：2h = 7200）。 */
    private long accessTtlSeconds = 7200;

    /** Refresh Token 有效期秒数（冻结：7d = 604800）。 */
    private long refreshTtlSeconds = 604800;

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public long getAccessTtlSeconds() {
        return accessTtlSeconds;
    }

    public void setAccessTtlSeconds(long accessTtlSeconds) {
        this.accessTtlSeconds = accessTtlSeconds;
    }

    public long getRefreshTtlSeconds() {
        return refreshTtlSeconds;
    }

    public void setRefreshTtlSeconds(long refreshTtlSeconds) {
        this.refreshTtlSeconds = refreshTtlSeconds;
    }
}
