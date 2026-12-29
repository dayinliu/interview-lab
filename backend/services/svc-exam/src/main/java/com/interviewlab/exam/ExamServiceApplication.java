package com.interviewlab.exam;

import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.common.security.JwtAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * exam-service 启动入口（svc-exam :8104，逻辑库 v2_exam，Redis db3）。
 *
 * <p>M4 全量业务：组卷配置与试卷（E1/E10~E12）/开考（E2，E4102 并发防线）/
 * 答题暂存与自评（E4/E5）/交卷与报告（E6/E8，自评加权评分）/弃考（E7）/
 * 我的考试（E9）/internal 统计（E13/E14）/管理写操作审计（O7）。</p>
 *
 * <p>排除 JwtAutoConfiguration：02 §4 冻结——JWT_SECRET 仅注入 gateway 与 svc-user，
 * 任何业务服务不得解析 Token，只读网关透传头（common-security UserContext）；
 * 不排除则 JwtTokenUtil 因无密钥构造抛错阻断启动。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 无环图：exam 只消费 bank 组卷选题 + admin 审计归口）
@EnableFeignClients(clients = {BankInternalClient.class, OpsAuditInternalClient.class})
@SpringBootApplication(exclude = JwtAutoConfiguration.class)
public class ExamServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExamServiceApplication.class, args);
    }
}
