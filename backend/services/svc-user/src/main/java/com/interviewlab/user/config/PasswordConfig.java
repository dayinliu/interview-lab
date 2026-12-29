package com.interviewlab.user.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * BCrypt 密码编码器（04 §6.1：1.0 密文原样迁移、登录算法兼容）。
 *
 * <p>仅引 spring-security-crypto 独立包（无 Security 过滤链）：
 * 认证统一由 gateway JwtAuth + UserContext 透传承担（02 §4），服务端不做 Spring Security。</p>
 */
@Configuration
public class PasswordConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
