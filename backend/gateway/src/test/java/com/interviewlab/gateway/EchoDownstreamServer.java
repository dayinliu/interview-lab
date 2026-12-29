package com.interviewlab.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 测试下游桩：把网关转发到本服务的请求回显为 JSON
 * （method/path/query/鉴权透传头），并统计请求数（用于「绝不透传下游」断言）。
 */
public class EchoDownstreamServer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AtomicLong requests = new AtomicLong();
    private DisposableServer server;

    public synchronized int start() {
        if (server != null) {
            return server.port();
        }
        server = HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((req, resp) -> {
                    requests.incrementAndGet();
                    String uri = req.uri();
                    int q = uri.indexOf('?');
                    String path = q >= 0 ? uri.substring(0, q) : uri;
                    String query = q >= 0 ? uri.substring(q + 1) : "";
                    Map<String, Object> headers = new LinkedHashMap<>();
                    for (String h : List.of("X-User-Id", "X-User-Name", "X-User-Role", "X-Request-Id",
                            "X-Gateway-External", "X-Forwarded-For")) {
                        String v = req.requestHeaders().get(h);
                        headers.put(h.toLowerCase(), v == null ? "" : v);
                    }
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("method", req.method().name());
                    body.put("path", path);
                    body.put("query", query);
                    body.put("headers", headers);
                    String json;
                    try {
                        json = MAPPER.writeValueAsString(body);
                    } catch (Exception e) {
                        json = "{}";
                    }
                    return resp.header("Content-Type", "application/json")
                            .sendString(reactor.core.publisher.Mono.just(json),
                                    java.nio.charset.StandardCharsets.UTF_8)
                            .then();
                })
                .bindNow(Duration.ofSeconds(10));
        return server.port();
    }

    public long requestCount() {
        return requests.get();
    }

    public synchronized void stop() {
        if (server != null) {
            server.disposeNow();
            server = null;
        }
    }
}
