package com.interviewlab.learning.it;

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
 * svc-learning L2 集成测试基座（06 §3，v2t_learn 测试库 + 本机 MySQL 3307/Redis 6379）。
 *
 * <p>身份模拟：02 §4 服务只信任网关透传头——按网关行为注入 X-User-Id/X-User-Name/
 * X-User-Role 头；匿名场景不带头（断言 401 G0201 服务端二次校验）。</p>
 *
 * <p>跨服务桩化（06 §3，HTTP 级）：各 IT 以静态 {@link StubBankServer}
 * （JDK HttpServer 本机等效）+ {@code @DynamicPropertySource} 把 Feign
 * bankInternalClient 指向真实 HTTP 栈（envelope JSON 反序列化全链路）。</p>
 *
 * <p>客户端用裸 RestTemplate（JDK HttpClient 工厂 + 空错误处理器）：需要原样拿到
 * 4xx/5xx envelope 做语义化 HTTP 状态断言（禁止 200 假成功的对偶要求）。</p>
 */
public abstract class LearningITSupport {

    static final ObjectMapper MAPPER = new ObjectMapper();

    /** 响应（语义化 HTTP 状态 + envelope），契约断言载体。 */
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

    /** 网关透传头模拟：USER 档。 */
    static HttpHeaders user(long id) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(id));
        headers.set("X-User-Name", "user-" + id);
        headers.set("X-User-Role", "USER");
        return headers;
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
