package com.interviewlab.exam.tracelab;

import feign.Request;
import feign.Retryer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ProbeBankClient 专有 Feign 子上下文配置（docs/08 §4 超时矩阵）：
 * 关闭重试、连接 300ms / 读 500ms、专用请求号拦截器在位。
 */
class ProbeFeignConfigTest {

    @Test
    void retryer_is_never_retry() {
        Retryer retryer = new ProbeFeignConfig().probeRetryer();
        assertThat(retryer).isSameAs(Retryer.NEVER_RETRY);
    }

    @Test
    void options_are_connect_300ms_read_500ms() {
        Request.Options options = new ProbeFeignConfig().probeRequestOptions();
        assertThat(options.connectTimeoutMillis()).isEqualTo(300);
        assertThat(options.readTimeoutMillis()).isEqualTo(500);
    }

    @Test
    void interceptor_is_probe_request_id_interceptor() {
        assertThat(new ProbeFeignConfig().probeRequestIdInterceptor())
                .isInstanceOf(ProbeRequestIdInterceptor.class);
    }
}
