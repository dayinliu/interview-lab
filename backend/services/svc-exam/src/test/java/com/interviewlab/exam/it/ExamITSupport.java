package com.interviewlab.exam.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.common.web.Result;
import org.mockito.Mockito;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/**
 * svc-exam L2 集成测试基座（06 §3，v2t_exam 测试库 + 本机 MySQL 3307/Redis 6379）。
 *
 * <p>身份模拟：02 §4 服务只信任网关透传头；跨服务桩化（06 §3）：
 * BankInternalClient（B32 组卷抽样，M2 short 适配）/ OpsAuditInternalClient（O7 审计）
 * 以 @MockBean 接口桩注入（离线无 WireMock 依赖，隔离语义等价）。</p>
 */
public abstract class ExamITSupport {

    static final ObjectMapper MAPPER = new ObjectMapper();

    static final long ADMIN_ID = 9L;

    record Resp(int status, JsonNode body) {
        int code() {
            return body.path("code").asInt(-1);
        }

        String codeText() {
            return body.path("code").asText();
        }

        JsonNode data() {
            return body.get("data");
        }
    }

    static RestTemplate buildClient() {
        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(java.net.http.HttpClient.newHttpClient());
        RestTemplate rest = new RestTemplate(factory);
        rest.setErrorHandler(new org.springframework.web.client.ResponseErrorHandler() {
            @Override
            public boolean hasError(org.springframework.http.client.ClientHttpResponse response) {
                return false;
            }

            @Override
            public void handleError(org.springframework.http.client.ClientHttpResponse response) {
                // no-op：由断言核验语义化状态码
            }
        });
        return rest;
    }

    static HttpHeaders anon() {
        return new HttpHeaders();
    }

    static HttpHeaders user(long id) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(id));
        headers.set("X-User-Name", "user-" + id);
        headers.set("X-User-Role", "USER");
        return headers;
    }

    static HttpHeaders admin() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(ADMIN_ID));
        headers.set("X-User-Name", "admin");
        headers.set("X-User-Role", "ADMIN");
        return headers;
    }

    /** 桩：审计上报静默成功（O7 异步归口，IT 不校验送达；接口级 mock，非本工单 HTTP 化范围）。 */
    static void stubAuditOk(OpsAuditInternalClient audit) {
        Mockito.reset(audit);
        Mockito.when(audit.audit(Mockito.any())).thenReturn(Result.ok());
    }

    static Resp get(RestTemplate rest, int port, String path, HttpHeaders headers) {
        ResponseEntity<String> response = rest.exchange(url(port, path), HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        return toResp(response);
    }

    static Resp send(RestTemplate rest, int port, String method, String path,
                     HttpHeaders headers, Object body) {
        HttpHeaders merged = new HttpHeaders();
        merged.addAll(headers);
        merged.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Object> entity = new HttpEntity<>(body, merged);
        ResponseEntity<String> response = rest.exchange(url(port, path),
                HttpMethod.valueOf(method), entity, String.class);
        return toResp(response);
    }

    static Resp delete(RestTemplate rest, int port, String path, HttpHeaders headers) {
        ResponseEntity<String> response = rest.exchange(url(port, path), HttpMethod.DELETE,
                new HttpEntity<>(headers), String.class);
        return toResp(response);
    }

    private static java.net.URI url(int port, String path) {
        return java.net.URI.create("http://127.0.0.1:" + port + path);
    }

    private static Resp toResp(ResponseEntity<String> response) {
        try {
            return new Resp(response.getStatusCode().value(),
                    MAPPER.readTree(response.getBody() == null ? "{}" : response.getBody()));
        } catch (Exception e) {
            throw new IllegalStateException("envelope 解析失败: " + response.getBody(), e);
        }
    }
}
