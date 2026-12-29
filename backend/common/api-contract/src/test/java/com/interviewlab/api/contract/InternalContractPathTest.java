package com.interviewlab.api.contract;

import com.interviewlab.api.contract.client.AiInternalClient;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.ExamInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.client.UserInternalClient;
import org.junit.jupiter.api.Test;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 契约一致性静态扫描（06 §3 ContractIT 的 L1 等价物）：
 * 校验每个 Feign 方法的路径/参数与 05 §5 internal 契约表一致
 * （A16~A18 / B31~B37 / L18~L19 / L21 / E13~E14 / I14~I15 / O7）。
 */
class InternalContractPathTest {

    private static final Map<Class<?>, ClientSpec> CLIENTS = Map.of(
            UserInternalClient.class,
            new ClientSpec("svc-user", "/internal/user", Map.of(
                    "batchUsers", new Ep("GET", "/users/batch", Set.of("ids")),
                    "statsSummary", new Ep("GET", "/stats/summary", Set.of()),
                    "statsTrend", new Ep("GET", "/stats/trend", Set.of("days")))),
            BankInternalClient.class,
            new ClientSpec("svc-bank", "/internal/bank", Map.of(
                    "routesBatch", new Ep("GET", "/routes/batch", Set.of("ids")),
                    "positions", new Ep("GET", "/positions", Set.of()),
                    "questionBriefs", new Ep("GET", "/questions/briefs", Set.of("position", "category", "page", "size")),
                    "questionsBatch", new Ep("GET", "/questions/batch", Set.of("ids")),
                    "questionsSample", new Ep("GET", "/questions/sample", Set.of("position", "categoryId", "difficulty", "count")),
                    "statsSummary", new Ep("GET", "/stats/summary", Set.of()),
                    "statsTrend", new Ep("GET", "/stats/trend", Set.of("days")))),
            LearningInternalClient.class,
            new ClientSpec("svc-learning", "/internal/learning", Map.of(
                    "summary", new Ep("GET", "/summary", Set.of("userId")),
                    "statsSummary", new Ep("GET", "/stats/summary", Set.of()),
                    "statsTrend", new Ep("GET", "/stats/trend", Set.of("days")))),
            ExamInternalClient.class,
            new ClientSpec("svc-exam", "/internal/exam", Map.of(
                    "statsSummary", new Ep("GET", "/stats/summary", Set.of()),
                    "statsTrend", new Ep("GET", "/stats/trend", Set.of("days")))),
            AiInternalClient.class,
            new ClientSpec("svc-ai", "/internal/ai", Map.of(
                    "statsSummary", new Ep("GET", "/stats/summary", Set.of()),
                    "statsTrend", new Ep("GET", "/stats/trend", Set.of("days")))),
            OpsAuditInternalClient.class,
            new ClientSpec("svc-admin", "/internal/ops", Map.of(
                    "audit", new Ep("POST", "/audit", Set.of())))
    );

    @Test
    void should_declare_all_18_internal_endpoints_matching_contract_doc() {
        int total = 0;
        for (Map.Entry<Class<?>, ClientSpec> entry : CLIENTS.entrySet()) {
            Class<?> client = entry.getKey();
            ClientSpec spec = entry.getValue();

            FeignClient feign = client.getAnnotation(FeignClient.class);
            assertThat(feign).as(client.getSimpleName() + " 缺少 @FeignClient").isNotNull();
            assertThat(feign.name()).as(client.getSimpleName()).isEqualTo(spec.serviceName);
            assertThat(feign.path()).as(client.getSimpleName()).isEqualTo(spec.basePath);
            assertThat(feign.fallbackFactory()).as(client.getSimpleName() + " 必须配置 fallbackFactory")
                    .isNotEqualTo(void.class);

            Set<String> declaredMethods = java.util.Arrays.stream(client.getMethods())
                    .filter(m -> java.lang.reflect.Modifier.isAbstract(m.getModifiers()))
                    .map(Method::getName)
                    .collect(Collectors.toSet());
            assertThat(declaredMethods).as(client.getSimpleName()).containsExactlyInAnyOrderElementsOf(spec.endpoints.keySet());

            for (Method method : client.getMethods()) {
                Ep expected = spec.endpoints.get(method.getName());
                if (expected == null) {
                    continue;
                }
                total++;
                if ("GET".equals(expected.http)) {
                    // AnnotationUtils 返回合成注解（@AliasFor value↔path 已合并），原始反射拿不到 path
                    GetMapping get = org.springframework.core.annotation.AnnotationUtils
                            .findAnnotation(method, GetMapping.class);
                    assertThat(get).as(client.getSimpleName() + "#" + method.getName()).isNotNull();
                    assertThat(get.path()).as(client.getSimpleName() + "#" + method.getName())
                            .containsExactly(expected.path);
                } else {
                    PostMapping post = org.springframework.core.annotation.AnnotationUtils
                            .findAnnotation(method, PostMapping.class);
                    assertThat(post).as(client.getSimpleName() + "#" + method.getName()).isNotNull();
                    assertThat(post.path()).as(client.getSimpleName() + "#" + method.getName())
                            .containsExactly(expected.path);
                }
                Set<String> params = java.util.Arrays.stream(method.getParameters())
                        .map(p -> p.getAnnotation(RequestParam.class))
                        .filter(rp -> rp != null)
                        .map(rp -> !rp.name().isEmpty() ? rp.name() : rp.value())
                        .filter(n -> !n.isEmpty())
                        .collect(Collectors.toSet());
                assertThat(params).as(client.getSimpleName() + "#" + method.getName() + " 参数")
                        .containsExactlyInAnyOrderElementsOf(expected.queryParams);
            }
        }
        assertThat(total).as("internal 契约端点总数").isEqualTo(18);
    }

    private record ClientSpec(String serviceName, String basePath, Map<String, Ep> endpoints) {
    }

    private record Ep(String http, String path, Set<String> queryParams) {
    }
}
