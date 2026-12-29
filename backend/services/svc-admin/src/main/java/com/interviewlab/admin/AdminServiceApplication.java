package com.interviewlab.admin;

import com.interviewlab.api.contract.client.AiInternalClient;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.ExamInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.client.UserInternalClient;
import com.interviewlab.admin.config.AdminServiceProperties;
import com.interviewlab.common.security.JwtAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * admin-service 启动入口（svc-admin :8106，逻辑库 v2_ops，Redis db5）。
 *
 * <p>M6（impl-ai-ops）：驾驶舱聚合（Feign 拉五服务统计，并发降级容忍）/
 * 审计日志归口（O7 异步入库 + O4 检索）/系统配置（O5/O6）——05 §5.4.7 全契约。</p>
 *
 * <p>排除 JwtAutoConfiguration：02 §4 冻结——JWT_SECRET 仅注入 gateway 与 svc-user，
 * 任何业务服务不得解析 Token，只读网关透传头（common-security UserContext）。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 无环图：admin 顶点汇聚五服务只读统计；
// OpsAuditInternalClient 为本服务自托管的 O7 端点，不自调、不装配）
@EnableFeignClients(clients = {AiInternalClient.class, BankInternalClient.class,
        ExamInternalClient.class, LearningInternalClient.class, UserInternalClient.class})
@EnableConfigurationProperties(AdminServiceProperties.class)
@SpringBootApplication(exclude = JwtAutoConfiguration.class)
public class AdminServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminServiceApplication.class, args);
    }
}
