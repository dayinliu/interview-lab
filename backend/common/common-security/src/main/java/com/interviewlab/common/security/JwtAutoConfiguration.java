package com.interviewlab.common.security;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * JwtTokenUtil 装配（双栈通用，gateway 与 svc-user 均经此使用）。
 * 密钥经 {@code lab.security.jwt.secret}（env {@code JWT_SECRET}）注入，
 * 为空或长度不足时构造抛错 = 启动 fail-fast（03 §7）。
 */
@AutoConfiguration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JwtTokenUtil jwtTokenUtil(JwtProperties properties) {
        return new JwtTokenUtil(properties.getSecret(),
                properties.getAccessTtlSeconds(), properties.getRefreshTtlSeconds());
    }
}
