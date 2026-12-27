package com.interviewlab.exam.tracelab;

import com.interviewlab.common.web.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

/**
 * trace-lab 验证专用 Feign Client（M0-2，docs/08 §3）：
 *
 * <ul>
 *   <li><b>独立注册</b>：{@code contextId="probeBankClient"} 与现有
 *       {@code BankInternalClient}（contextId=bankInternalClient）严格隔离，
 *       <b>不修改</b>任何现有契约；仅由 {@link TraceLabProbeConfig} 在双开关门禁下装配；</li>
 *   <li>专有 {@link ProbeFeignConfig}：关闭重试（{@code Retryer.NEVER_RETRY}）、
 *       连接超时 300ms / 读超时 500ms（供超时与降级场景）、专用请求号拦截器；</li>
 *   <li>仅透传合法 {@code X-Request-Id}（见 {@link ProbeRequestIdInterceptor}），
 *       绝不复制 Authorization/Cookie/Forwarded/X-Forwarded-*；</li>
 *   <li>目标端点 {@code /internal/bank/_trace/probe} 仅由 trace-lab 探针控制器提供，
 *       保留 {@code InternalAccessFilter} 的外部特征头拦截。</li>
 * </ul>
 */
@FeignClient(name = "svc-bank", contextId = "probeBankClient", path = "/internal/bank",
        configuration = ProbeFeignConfig.class)
public interface ProbeBankClient {

    /**
     * bank 内部探针（正常：JDBC SELECT 1 + Redis GET m02:probe:sentinel 两个真实只读 EXIT span；
     * error/timeout：bank 侧固定故障注入）。
     *
     * @param scenario 白名单枚举：normal/error/timeout（bank 侧同样严格校验）
     */
    @GetMapping("/_trace/probe")
    Result<Map<String, Object>> probe(@RequestParam("scenario") String scenario);
}
