package com.interviewlab.bank.integration;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.security.UserPrincipal;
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
 * 审计上报单测（O7 最终一致语义：异步归口、失败仅 WARN 不回滚业务、actor 并入 detail）。
 */
class BankAuditReporterTest {

    @Test
    void report_async_should_deliver_entry_with_actor_in_detail() {
        OpsAuditInternalClient client = mock(OpsAuditInternalClient.class);
        // 同线程 executor：断言确定性行为
        BankAuditReporter reporter = new BankAuditReporter(client, Runnable::run);
        reporter.reportAsync(new UserPrincipal(9L, "admin", "ADMIN"), "QUESTION_CREATE", 42L,
                Map.of("title", "标题"), "10.0.0.1");
        ArgumentCaptor<AuditLogDTO> captor = ArgumentCaptor.forClass(AuditLogDTO.class);
        verify(client).audit(captor.capture());
        AuditLogDTO entry = captor.getValue();
        assertThat(entry.service()).isEqualTo("svc-bank");
        assertThat(entry.action()).isEqualTo("QUESTION_CREATE");
        assertThat(entry.targetId()).isEqualTo("42");
        assertThat(entry.detail()).contains("actorId").contains("标题");
        assertThat(entry.ip()).isEqualTo("10.0.0.1");
    }

    @Test
    void report_async_should_swallow_downstream_failure() {
        OpsAuditInternalClient client = mock(OpsAuditInternalClient.class);
        doThrow(new RuntimeException("svc-admin unreachable")).when(client).audit(any());
        BankAuditReporter reporter = new BankAuditReporter(client, Runnable::run);
        // 不抛异常 = 审计最终一致（失败不回滚业务）
        reporter.reportAsync(null, "QUESTION_DELETE", 1L, Map.of(), null);
        verify(client, timeout(100)).audit(any());
    }

    @Test
    void report_async_generic_target_type_should_be_carried_through() {
        // rev N2 收口：B18 导入/B22 质检/B23~B30 体系写走通用重载，targetType 逐字透传
        OpsAuditInternalClient client = mock(OpsAuditInternalClient.class);
        BankAuditReporter reporter = new BankAuditReporter(client, Runnable::run);
        reporter.reportAsync(new UserPrincipal(9L, "admin", "ADMIN"), "IMPORT_RUN",
                "import_batch", 7L, Map.of("dryRun", false, "inserted", 27), "10.0.0.2");
        ArgumentCaptor<AuditLogDTO> captor = ArgumentCaptor.forClass(AuditLogDTO.class);
        verify(client).audit(captor.capture());
        AuditLogDTO entry = captor.getValue();
        assertThat(entry.service()).isEqualTo("svc-bank");
        assertThat(entry.action()).isEqualTo("IMPORT_RUN");
        assertThat(entry.targetType()).isEqualTo("import_batch");
        assertThat(entry.targetId()).isEqualTo("7");
        assertThat(entry.detail()).contains("dryRun").contains("27");
    }

    @Test
    void report_async_generic_target_should_swallow_downstream_failure() {
        // 失败降级：通用通道与 QUESTION_* 通道同样最终一致（不重试不回滚不抛出）
        OpsAuditInternalClient client = mock(OpsAuditInternalClient.class);
        doThrow(new RuntimeException("feign timeout")).when(client).audit(any());
        BankAuditReporter reporter = new BankAuditReporter(client, Runnable::run);
        reporter.reportAsync(null, "QC_HANDLE", "qc_issue", 3L, Map.of("handleStatus", "fixed"), null);
        verify(client, timeout(100)).audit(any());
    }

    @Test
    void mdc_decorator_should_restore_clean_context() {
        var decorator = BankAuditReporter.mdcPropagatingDecorator();
        org.slf4j.MDC.put("traceId", "t-1");
        Runnable decorated = decorator.decorate(() ->
                assertThat(org.slf4j.MDC.get("traceId")).isEqualTo("t-1"));
        org.slf4j.MDC.clear();
        decorated.run();
        assertThat(org.slf4j.MDC.get("traceId")).isNull();
    }
}
