package com.interviewlab.gateway.filter;

import com.interviewlab.gateway.web.GatewayJsonResponses;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.stereotype.Component;

/**
 * 路由级角色校验过滤器工厂（02 §3.2「RoleCheckGatewayFilterFactory 按 Path 断言强制 ADMIN」）。
 * 在 application.yml 各管理路由上以 {@code RoleCheck} 声明；校验逻辑与全局 backstop
 * {@link RoleCheckGlobalFilter#enforce} 同源（JWT 过滤器写入的身份必须为 ADMIN）。
 */
@Component
public class RoleCheckGatewayFilterFactory extends AbstractGatewayFilterFactory<RoleCheckGatewayFilterFactory.Config> {

    public static final String NAME = "RoleCheck";

    private final GatewayJsonResponses responses;

    public RoleCheckGatewayFilterFactory(GatewayJsonResponses responses) {
        super(Config.class);
        this.responses = responses;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> RoleCheckGlobalFilter.enforce(exchange, chain, responses);
    }

    /** 无参配置占位。 */
    public static class Config {
    }
}
