package com.interviewlab.learning;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * svc-learning 离线切片（test profile，06 四层体系 L1）：
 * Nacos/DB/Redis 全部关闭或排除自动装配，无任何外部依赖跑通应用上下文，
 * 验证冻结配置（端口 8103 / 服务名）与 health / v3/api-docs 暴露。
 *
 * <p>冻结端口与 prometheus 暴露断言取自 jar 内 application.yml（RANDOM_PORT 会以
 * 内联属性覆盖 server.port；/actuator/prometheus 在冻结矩阵 Boot 3.2.5 +
 * micrometer 1.12.5（旧 simpleclient）下端点未激活，02 §12 属"留口子"配置，
 * 升级 micrometer 1.13+ 后自动点亮，此处仅锁定配置在位）。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class LearningServiceApplicationTest {

    // M3 起上下文含业务 Bean（Service/Mapper）：离线切片以 @MockBean 桩掉存储边界
    // （与 svc-bank/svc-user 离线切片同款，业务行为归 L2）
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.learning.mapper.FavoriteMapper favoriteMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.learning.mapper.LearnRecordMapper learnRecordMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.learning.mapper.WrongBookMapper wrongBookMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.learning.mapper.NoteMapper noteMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.learning.mapper.ReviewPlanMapper reviewPlanMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.learning.mapper.RouteProgressMapper routeProgressMapper;

    @Autowired
    private Environment environment;

    @Autowired
    private TestRestTemplate restTemplate;

    private static Properties frozenConfig() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        return yaml.getObject();
    }

    @Test
    void contextLoads() {
    }

    @Test
    void frozenPortAndServiceNameAreConfigured() {
        assertThat(frozenConfig().getProperty("server.port")).isEqualTo("8103");
        assertThat(environment.getProperty("spring.application.name")).isEqualTo("svc-learning");
        assertThat(environment.getProperty("spring.cloud.nacos.discovery.group")).isEqualTo("V2_GROUP");
    }

    @Test
    void healthEndpointIsUp() {
        ResponseEntity<String> response = restTemplate.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void apiDocsExposeServiceTitle() {
        ResponseEntity<String> response = restTemplate.getForEntity("/v3/api-docs", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("learning-service API");
    }

    @Test
    void prometheusExposureIsFrozenConfigured() {
        assertThat(frozenConfig().getProperty("management.endpoints.web.exposure.include"))
                .contains("prometheus");
        assertThat(environment.getProperty("management.endpoints.web.exposure.include"))
                .contains("prometheus");
    }
}
