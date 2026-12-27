package com.interviewlab.exam.tracelab;

import feign.Request;
import feign.Retryer;
import org.springframework.context.annotation.Bean;

import java.util.concurrent.TimeUnit;

/**
 * {@link ProbeBankClient} 专有 Feign 子上下文配置（M0-2，docs/08 §4 故障矩阵）：
 *
 * <ul>
 *   <li><b>关闭重试</b>：{@code Retryer.NEVER_RETRY}——超时场景绝不重复触发 bank 故障注入；</li>
 *   <li><b>读超时 500ms</b>（bank 固定延迟 1500ms 触发超时）+ 连接超时 300ms；</li>
 *   <li>专用 {@link ProbeRequestIdInterceptor}（仅透传合法请求号）。</li>
 * </ul>
 *
 * <p><b>普通类、无 @Configuration 注解</b>：仅经 @FeignClient(configuration=...) 装入
 * probeBankClient 子上下文，绝不被组件扫描——不污染全局 Feign 配置与现有
 * bankInternalClient 契约行为。</p>
 */
public class ProbeFeignConfig {

    /** 关闭 Feign 重试（超时/降级场景红线：单次触发，可核对迟到请求结束与线程释放）。 */
    @Bean
    public Retryer probeRetryer() {
        return Retryer.NEVER_RETRY;
    }

    /** 连接 300ms / 读 500ms：专有 Options 只对 probeBankClient 生效。 */
    @Bean
    public Request.Options probeRequestOptions() {
        return new Request.Options(300L, TimeUnit.MILLISECONDS, 500L, TimeUnit.MILLISECONDS, true);
    }

    @Bean
    public ProbeRequestIdInterceptor probeRequestIdInterceptor() {
        return new ProbeRequestIdInterceptor();
    }
}
