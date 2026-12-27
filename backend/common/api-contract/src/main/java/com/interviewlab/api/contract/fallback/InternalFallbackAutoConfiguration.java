package com.interviewlab.api.contract.fallback;

import com.interviewlab.api.contract.client.AiInternalClient;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.ExamInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.client.UserInternalClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 6 个 FallbackFactory 经本自动配置注册为容器 bean
 * （@FeignClient(fallbackFactory=...) 要求 bean 可查；
 * 消费方 @EnableFeignClients 只扫描契约包的接口，不会扫 @Component，
 * 故统一在此装配，消费方零配置）。
 */
@AutoConfiguration
public class InternalFallbackAutoConfiguration {

    @Bean
    public UserInternalClientFallbackFactory userInternalClientFallbackFactory() {
        return new UserInternalClientFallbackFactory();
    }

    @Bean
    public BankInternalClientFallbackFactory bankInternalClientFallbackFactory() {
        return new BankInternalClientFallbackFactory();
    }

    @Bean
    public LearningInternalClientFallbackFactory learningInternalClientFallbackFactory() {
        return new LearningInternalClientFallbackFactory();
    }

    @Bean
    public ExamInternalClientFallbackFactory examInternalClientFallbackFactory() {
        return new ExamInternalClientFallbackFactory();
    }

    @Bean
    public AiInternalClientFallbackFactory aiInternalClientFallbackFactory() {
        return new AiInternalClientFallbackFactory();
    }

    @Bean
    public OpsAuditInternalClientFallbackFactory opsAuditInternalClientFallbackFactory() {
        return new OpsAuditInternalClientFallbackFactory();
    }
}

