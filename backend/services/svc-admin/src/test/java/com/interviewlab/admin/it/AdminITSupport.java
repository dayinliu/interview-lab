package com.interviewlab.admin.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/**
 * svc-admin L2 集成测试基座（06 §3，v2t_ops 测试库 + scratch MySQL 3307/Redis 6379 db5）。
 * 身份模拟：02 §4 服务只信任网关透传头——按网关行为注入 X-User-Id/X-User-Name/
 * X-User-Role 头；匿名/USER 场景用于二次校验（O2101）断言。
 */
public abstract class AdminITSupport {

    static final ObjectMapper MAPPER = new ObjectMapper();

    static final long ADMIN_ID = 9L;

    /** 响应（语义化 HTTP 状态 + envelope），契约断言载体。 */
    record Resp(int status, JsonNode body, HttpHeaders headers) {
        int code() {
            return body.path("code").asInt(-1);
        }

        String codeText() {
            return body.path("code").asText();
        }

        JsonNode data() {
            return body.get("data");
        }

        String retryAfter() {
            return headers == null ? null : headers.getFirst("Retry-After");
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

    /** 网关透传头模拟：USER 档（绕过网关直访管理端的越权样本）。 */
    static HttpHeaders user(long id) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(id));
        headers.set("X-User-Name", "user-" + id);
        headers.set("X-User-Role", "USER");
        return headers;
    }

    /** 网关透传头模拟：ADMIN 档（RoleCheck 通过后的服务端视角）。 */
    static HttpHeaders admin() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(ADMIN_ID));
        headers.set("X-User-Name", "admin");
        headers.set("X-User-Role", "ADMIN");
        return headers;
    }

    static Resp get(RestTemplate rest, int port, String path, HttpHeaders headers) {
        ResponseEntity<String> response = rest.exchange(
                java.net.URI.create("http://127.0.0.1:" + port + path), HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        return toResp(response);
    }

    static Resp send(RestTemplate rest, int port, String method, String path,
                     HttpHeaders headers, Object body) {
        HttpHeaders merged = new HttpHeaders();
        merged.addAll(headers);
        merged.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange(
                java.net.URI.create("http://127.0.0.1:" + port + path),
                HttpMethod.valueOf(method), new HttpEntity<>(body, merged), String.class);
        return toResp(response);
    }

    private static Resp toResp(ResponseEntity<String> response) {
        try {
            return new Resp(response.getStatusCode().value(),
                    MAPPER.readTree(response.getBody() == null ? "{}" : response.getBody()),
                    response.getHeaders());
        } catch (Exception e) {
            throw new IllegalStateException("envelope 解析失败: " + response.getBody(), e);
        }
    }
}
