package com.interviewlab.user.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * springdoc 文档元信息（03 §8）：springdoc 仅作调试视图，
 * gateway /docs 聚合各服务 /v3/api-docs 时按此标题/版本展示。
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI userServiceOpenApi() {
        return new OpenAPI().info(new Info()
                .title("user-service API")
                .version("0.1.0-SNAPSHOT")
                .description("user-service（svc-user :8101）：注册/登录/双 Token/资料/用户管理"));
    }
}
