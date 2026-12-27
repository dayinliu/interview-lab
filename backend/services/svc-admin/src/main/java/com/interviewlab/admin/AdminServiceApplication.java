package com.interviewlab.admin;

import com.interviewlab.common.security.JwtAutoConfiguration;
import com.interviewlab.api.contract.client.AiInternalClient;
import com.interviewlab.api.contract.client. BankInternalClient;
import com.interviewlab.api.contract.client. ExamInternalClient;
import com.interviewlab.api.contract.client. LearningInternalClient;
import com.interviewlab.api.contract.client. OpsAuditInternalClient;
import com.interviewlab.api.contract.client. UserInternalClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * admin-service 启动入口（svc-admin :8106，逻辑库 lab_ops，Redis db5）。
 *
 * <p>M0-1 空壳：仅验证「可启动 + 可注册 Nacos + /actuator/health 与 /v3/api-docs 可达」。
 * 业务实现（驾驶舱聚合：Feign 拉各服务统计/审计日志归口/系统配置）
 * 自 M1+ 里程碑按 02 §2 职责边界逐步填充，本类不承载业务。</p>
 *
 * <p>排除 JwtAutoConfiguration：02 §4 冻结——JWT_SECRET 仅注入 gateway 与 svc-user，
 * 任何业务服务不得解析 Token，只读网关透传头（common-security UserContext）；
 * 不排除则 JwtTokenUtil 因无密钥构造抛错阻断启动。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 / rev-arch R1：只装配本服务实际消费的 Client，防依赖环）
@EnableFeignClients(clients = {AiInternalClient.class, BankInternalClient.class, ExamInternalClient.class, LearningInternalClient.class, OpsAuditInternalClient.class, UserInternalClient.class})
@SpringBootApplication(exclude = JwtAutoConfiguration.class)
public class AdminServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminServiceApplication.class, args);
    }
}
