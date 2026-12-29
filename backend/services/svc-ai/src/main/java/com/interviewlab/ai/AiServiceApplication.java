package com.interviewlab.ai;

import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.common.security.JwtAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * ai-service 启动入口（svc-ai :8105，逻辑库 v2_ai，Redis db4）。
 *
 * <p>M5（impl-ai-ops）：AI 问答（SSE）/题目上下文注入/AI 模拟面试/评分报告/配额/
 * DeepSeek 上游代理（02 §2 职责边界；05 §5.4.6 I1~I15 全契约）。</p>
 *
 * <p>排除 JwtAutoConfiguration：02 §4 冻结——JWT_SECRET 仅注入 gateway 与 svc-user，
 * 任何业务服务不得解析 Token，只读网关透传头（common-security UserContext）；
 * 不排除则 JwtTokenUtil 因无密钥构造抛错阻断启动。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 无环图：ai→bank 题目上下文/抽样、ai→learning 弱项摘要只读；
// OpsAuditInternalClient 为 O7 管理写审计归口）
@EnableFeignClients(clients = {BankInternalClient.class, LearningInternalClient.class,
        OpsAuditInternalClient.class})
@SpringBootApplication(exclude = JwtAutoConfiguration.class)
public class AiServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiServiceApplication.class, args);
    }
}
