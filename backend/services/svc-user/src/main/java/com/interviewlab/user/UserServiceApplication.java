package com.interviewlab.user;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.user.config.UserServiceProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * user-service 启动入口（svc-user :8101，逻辑库 v2_user，Redis db0）。
 *
 * <p>M1（impl-user）：05 契约 A1~A18 全量业务——注册/账密登录/双 Token 刷新/
 * 退出+Redis 黑名单 jti/微信 mock 扫码/资料/密码/管理端/内部批量与统计。</p>
 *
 * <p>本服务是除 gateway 外唯一持有 {@code JwtTokenUtil} 的服务（02 §4：JWT_SECRET
 * 仅注入 gateway 与 svc-user），经 common-security 的 JwtAutoConfiguration 装配，
 * 密钥缺失或长度不足 32 字节时启动即 fail-fast（03 §7）。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 / rev-arch R1：只装配本服务实际消费的 Client，防依赖环）
@EnableFeignClients(clients = {OpsAuditInternalClient.class})
// 业务配置（注册开关/微信 mock/限流），真实值经环境变量注入（03 §7）
@EnableConfigurationProperties(UserServiceProperties.class)
@SpringBootApplication
public class UserServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserServiceApplication.class, args);
    }
}
