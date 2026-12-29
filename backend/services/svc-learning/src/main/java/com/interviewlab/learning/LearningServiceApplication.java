package com.interviewlab.learning;

import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.common.security.JwtAutoConfiguration;
import com.interviewlab.learning.config.LearningProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * learning-service 启动入口（svc-learning :8103，逻辑库 v2_learn，Redis db2）。
 *
 * <p>M3 全量业务：收藏（L2~L4）/学习进度（L1/L5~L7/L20）/错题本（L8~L10）/笔记（L11~L13）/
 * SRS 复习（L14/L15）/路线进度（R1/R2）/仪表盘与工作台（L16/L17）/internal（L18/L19/L21）。</p>
 *
 * <p>排除 JwtAutoConfiguration：02 §4 冻结——JWT_SECRET 仅注入 gateway 与 svc-user，
 * 任何业务服务不得解析 Token，只读网关透传头（common-security UserContext）；
 * 不排除则 JwtTokenUtil 因无密钥构造抛错阻断启动。</p>
 */
@EnableDiscoveryClient
// Feign 装配显式收口（02 §8 无环图：learning 只消费 bank 题目快照；无管理端写操作故无审计上报）
@EnableFeignClients(clients = {BankInternalClient.class})
@EnableConfigurationProperties(LearningProperties.class)
@SpringBootApplication(exclude = JwtAutoConfiguration.class)
public class LearningServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(LearningServiceApplication.class, args);
    }
}
