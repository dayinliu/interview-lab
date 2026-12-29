package com.interviewlab.bank.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * svc-bank L2 集成测试基座（06 §3，v2t_bank 测试库 + 本机 MySQL/Redis）。
 *
 * <p>身份模拟：02 §4 服务只信任网关透传头——按网关行为注入 X-User-Id/X-User-Name/
 * X-User-Role 头；匿名场景不带头。经网关的 Bearer 真链路由 E2E 验证。</p>
 *
 * <p>客户端用裸 RestTemplate（JDK HttpClient 工厂 + 空错误处理器）：需要原样拿到
 * 4xx/5xx envelope 做语义化 HTTP 状态断言（禁止 200 假成功的对偶要求），
 * 与 svc-user IT 同款（规避 Apache HttpClient 401 重试问题）。</p>
 */
public abstract class BankITSupport {

    static final ObjectMapper MAPPER = new ObjectMapper();

    static final long ADMIN_ID = 9L;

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

    /** 网关透传头模拟：ADMIN 档（/admin/** RoleCheck 通过后的服务端视角）。 */
    static HttpHeaders admin() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(ADMIN_ID));
        headers.set("X-User-Name", "admin");
        headers.set("X-User-Role", "ADMIN");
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

    static Resp put(RestTemplate rest, int port, String path, HttpHeaders headers) {
        ResponseEntity<String> response = rest.exchange(url(port, path), HttpMethod.PUT,
                new HttpEntity<>(headers), String.class);
        return toResp(response);
    }

    static Resp delete(RestTemplate rest, int port, String path, HttpHeaders headers) {
        ResponseEntity<String> response = rest.exchange(url(port, path), HttpMethod.DELETE,
                new HttpEntity<>(headers), String.class);
        return toResp(response);
    }

    /**
     * B18 导入：multipart files[]（07 契约字段名，兼容 files）& dryRun。
     * fileContents: 文件名 → 内容文本（UTF-8）。
     */
    static Resp importFiles(RestTemplate rest, int port, Map<String, String> fileContents,
                            boolean dryRun) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        for (Map.Entry<String, String> entry : fileContents.entrySet()) {
            ByteArrayResource resource = new ByteArrayResource(
                    entry.getValue().getBytes(StandardCharsets.UTF_8)) {
                @Override
                public String getFilename() {
                    return entry.getKey();
                }
            };
            body.add("files[]", resource);
        }
        body.add("dryRun", String.valueOf(dryRun));
        HttpHeaders headers = admin();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<String> response = rest.exchange(url(port, "/admin/import"),
                HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
        return toResp(response);
    }

    /** 测试资源样例文本（samples/ 夹具，07 §6 标杆与扩展样例）。 */
    static String sample(String name) throws java.io.IOException {
        try (var in = BankITSupport.class.getResourceAsStream("/samples/" + name)) {
            if (in == null) {
                throw new IllegalStateException("样例不存在: " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * 预编码 URI 对象（java.net.URI 直传 RestTemplate.exchange）：
     * String 重载会经 DefaultUriBuilderFactory 把已编码的 %XX 再编码（双重编码），
     * 导致 CJK 查询参数（search q / enterpriseTag）在服务端不可还原——
     * 测试内手工 URL-encode 后必须走 URI 重载。
     */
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
