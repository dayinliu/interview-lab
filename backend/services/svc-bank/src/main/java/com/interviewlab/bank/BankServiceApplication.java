package com.interviewlab.bank;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.bank.config.BankServiceProperties;
import com.interviewlab.common.security.JwtAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * bank-service 启动入口（svc-bank :8102，逻辑库 v2_bank，Redis db1）。
 *
 * <p>M2 全量业务：岗位/分类/知识点树（B1~B3/B23~B26）、9 维题目（B4~B7/B12~B17）、
 * 标签、路线与题单内容（B8~B11/B27~B30）、v2 导入 upsert（B18~B20，07 §2~§5 机检管线）、
 * 质检工作台（B21/B22）、internal 快照与统计（B31~B34）。</p>
 *
 * <p>排除 JwtAutoConfiguration：02 §4 冻结——JWT_SECRET 仅注入 gateway 与 svc-user，
 * 任何业务服务不得解析 Token，只读网关透传头（common-security UserContext）；
 * 不排除则 JwtTokenUtil 因无密钥构造抛错阻断启动。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 / rev-arch R1：只装配本服务实际消费的 Client，防依赖环）
@EnableFeignClients(clients = {OpsAuditInternalClient.class})
@EnableConfigurationProperties(BankServiceProperties.class)
@SpringBootApplication(exclude = JwtAutoConfiguration.class)
public class BankServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BankServiceApplication.class, args);
    }
}
