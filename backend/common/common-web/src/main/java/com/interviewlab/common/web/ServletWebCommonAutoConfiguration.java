package com.interviewlab.common.web;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;

/**
 * common-web Servlet 装配入口。
 *
 * <p><b>关键兼容性</b>：仅 SERVLET 应用（业务服务）装配 {@link TraceIdFilter} 与
 * {@link GlobalExceptionHandler}；gateway（WebFlux）引入本模块时本配置不激活，
 * 绝不触发 Servlet 类加载。POJO（Result/ErrorCode/BizException/PageReq/PageVO）无装配，双栈通用。</p>
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ServletWebCommonAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public TraceIdFilter traceIdFilter() {
        return new TraceIdFilter();
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler() {
        return new GlobalExceptionHandler();
    }
}
