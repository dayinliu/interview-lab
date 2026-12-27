package com.interviewlab.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * gateway-service :8080（02 §2）——对外唯一入口。
 * 职责收口：路由（StripPrefix=2）/ JWT 校验 / 角色校验 / Sentinel 网关流控 /
 * traceId 注入 / CORS。零业务逻辑、零 DB 访问；/internal/** 永不路由（02 §3.2）。
 */
@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
