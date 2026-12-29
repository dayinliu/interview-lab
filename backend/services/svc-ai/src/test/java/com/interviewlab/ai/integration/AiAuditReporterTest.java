package com.interviewlab.ai.integration;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.Result;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * 审计上报 L1（O7 归口契约，同 svc-bank BankAuditReporter 范式）：
 * actor 注入 detail、异步到达、失败不重试不抛出（审计最终一致）。
 */
class AiAuditReporterTest {

    @Test
    void report_should_async_deliver_entry_with_actor_and_detail() {
        OpsAuditInternalClient client = mock(OpsAuditInternalClient.class);
        when2Ok(client);
        AiAuditReporter reporter = new AiAuditReporter(client, Runnable::run);

        reporter.reportAsync(new UserPrincipal(7L, "admin", "ADMIN"),
                "QUOTA_CONFIG_UPDATE", "ai_quota_config", "quota",
                Map.of("chatDailyLimit", 30), "127.0.0.1");

        ArgumentCaptor<AuditLogDTO> captor = ArgumentCaptor.forClass(AuditLogDTO.class);
        verify(client, timeout(1000)).audit(captor.capture());
        AuditLogDTO entry = captor.getValue();
        assertThat(entry.service()).isEqualTo("svc-ai");
        assertThat(entry.action()).isEqualTo("QUOTA_CONFIG_UPDATE");
        assertThat(entry.targetType()).isEqualTo("ai_quota_config");
        assertThat(entry.detail()).contains("actorId").contains("7").contains("chatDailyLimit");
    }

    @Test
    void report_should_swallow_feign_failure_without_retry() {
        OpsAuditInternalClient client = mock(OpsAuditInternalClient.class);
        doThrow(new RuntimeException("feign down")).when(client).audit(any());
        AiAuditReporter reporter = new AiAuditReporter(client, Runnable::run);

        // 不抛出（O7：失败仅 WARN，不重试不回滚）
        reporter.reportAsync(null, "QUOTA_CONFIG_UPDATE", "ai_quota_config", "quota",
                Map.of(), null);
        verify(client, timeout(1000)).audit(any());
    }

    private static void when2Ok(OpsAuditInternalClient client) {
        org.mockito.Mockito.when(client.audit(any())).thenReturn(Result.ok());
    }
}
