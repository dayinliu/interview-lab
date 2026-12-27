package com.interviewlab.learning.config;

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
    public OpenAPI learningServiceOpenApi() {
        return new OpenAPI().info(new Info()
                .title("learning-service API")
                .version("0.1.0-SNAPSHOT")
                .description("learning-service（svc-learning :8103）：收藏/进度/错题本/笔记/SRS/路线进度/工作台"));
    }
}
