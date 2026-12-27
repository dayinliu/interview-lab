package com.interviewlab.learning;

import com.interviewlab.common.security.JwtAutoConfiguration;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client. OpsAuditInternalClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * learning-service 启动入口（svc-learning :8103，逻辑库 lab_learn，Redis db2）。
 *
 * <p>M0-1 空壳：仅验证「可启动 + 可注册 Nacos + /actuator/health 与 /v3/api-docs 可达」。
 * 业务实现（收藏/学习进度/错题本/笔记/SRS 复习队列/路线进度/工作台与图表聚合）
 * 自 M1+ 里程碑按 02 §2 职责边界逐步填充，本类不承载业务。</p>
 *
 * <p>排除 JwtAutoConfiguration：02 §4 冻结——JWT_SECRET 仅注入 gateway 与 svc-user，
 * 任何业务服务不得解析 Token，只读网关透传头（common-security UserContext）；
 * 不排除则 JwtTokenUtil 因无密钥构造抛错阻断启动。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 / rev-arch R1：只装配本服务实际消费的 Client，防依赖环）
@EnableFeignClients(clients = {BankInternalClient.class, OpsAuditInternalClient.class})
@SpringBootApplication(exclude = JwtAutoConfiguration.class)
public class LearningServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(LearningServiceApplication.class, args);
    }
}
