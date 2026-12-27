package com.interviewlab.common.security;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;

/**
 * common-security Servlet 装配入口：
 * {@link UserContextFilter} 与 {@link InternalAccessFilter} 仅在 SERVLET 应用装配；
 * gateway（WebFlux）引入本模块只激活 {@link JwtAutoConfiguration}，绝不触发 Servlet 类加载。
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityServletAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public UserContextFilter userContextFilter() {
        return new UserContextFilter();
    }

    @Bean
    @ConditionalOnMissingBean
    public InternalAccessFilter internalAccessFilter() {
        return new InternalAccessFilter();
    }
}
