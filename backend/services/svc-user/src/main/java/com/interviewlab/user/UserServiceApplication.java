package com.interviewlab.user;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * user-service 启动入口（svc-user :8101，逻辑库 lab_user，Redis db0）。
 *
 * <p>M0-1 空壳：仅验证「可启动 + 可注册 Nacos + /actuator/health 与 /v3/api-docs 可达」。
 * 业务实现（注册/账密登录/微信 mock 登录/双 Token/退出黑名单/资料/密码/用户管理）
 * 自 M1+ 里程碑按 02 §2 职责边界逐步填充，本类不承载业务。</p>
 *
 * <p>本服务是除 gateway 外唯一持有 {@code JwtTokenUtil} 的服务（02 §4：JWT_SECRET
 * 仅注入 gateway 与 svc-user），经 common-security 的 JwtAutoConfiguration 装配，
 * 密钥缺失或长度不足 32 字节时启动即 fail-fast（03 §7）。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 / rev-arch R1：只装配本服务实际消费的 Client，防依赖环）
@EnableFeignClients(clients = {OpsAuditInternalClient.class})
@SpringBootApplication
public class UserServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserServiceApplication.class, args);
    }
}
