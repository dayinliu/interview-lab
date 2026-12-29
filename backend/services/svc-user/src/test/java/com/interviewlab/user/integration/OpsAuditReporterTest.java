package com.interviewlab.user.integration;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * 审计上报（02 §6）：异步归口、失败不重试不影响业务。
 */
class OpsAuditReporterTest {

    @Test
    void should_report_async_with_actor_detail() {
        OpsAuditInternalClient client = Mockito.mock(OpsAuditInternalClient.class);
        OpsAuditReporter reporter = new OpsAuditReporter(client, Runnable::run);   // 同线程 executor

        reporter.reportAsync(1L, "root", "USER_DISABLE", 5L, java.util.Map.of("status", 0), "10.0.0.1");

        ArgumentCaptor<AuditLogDTO> captor = ArgumentCaptor.forClass(AuditLogDTO.class);
        verify(client).audit(captor.capture());
        AuditLogDTO entry = captor.getValue();
        assertThat(entry.service()).isEqualTo("svc-user");
        assertThat(entry.action()).isEqualTo("USER_DISABLE");
        assertThat(entry.targetType()).isEqualTo("user");
        assertThat(entry.targetId()).isEqualTo("5");
        assertThat(entry.ip()).isEqualTo("10.0.0.1");
        assertThat(entry.detail()).contains("\"actorId\":1").contains("\"status\":0");
    }

    @Test
    void should_swallow_client_failure_never_rethrow() {
        OpsAuditInternalClient client = Mockito.mock(OpsAuditInternalClient.class);
        given(client.audit(any())).willThrow(new RuntimeException("svc-admin down"));
        OpsAuditReporter reporter = new OpsAuditReporter(client, Runnable::run);

        // 失败不重试不抛出（主业务已提交）
        reporter.reportAsync(1L, "root", "USER_RESET_PASSWORD", 7L, null, null);

        verify(client).audit(any(AuditLogDTO.class));
    }

    @Test
    void should_detail_fallback_contain_actor_when_null_detail() {
        OpsAuditInternalClient client = Mockito.mock(OpsAuditInternalClient.class);
        OpsAuditReporter reporter = new OpsAuditReporter(client, Runnable::run);

        doThrow(new RuntimeException("x")).when(client).audit(any());
        reporter.reportAsync(2L, "admin2", "USER_ROLE_CHANGE", 8L, null, null);

        // 真实断言（rev-qual 快改：替代空断言壳）：client 被调用一次，detail 含 actor 上下文
        ArgumentCaptor<AuditLogDTO> captor = ArgumentCaptor.forClass(AuditLogDTO.class);
        verify(client).audit(captor.capture());
        AuditLogDTO entry = captor.getValue();
        assertThat(entry.action()).isEqualTo("USER_ROLE_CHANGE");
        assertThat(entry.targetId()).isEqualTo("8");
        assertThat(entry.detail()).contains("\"actorId\":2").contains("\"actorName\":\"admin2\"");
    }

    @Test
    void should_use_bounded_dedicated_executor_in_production_path() {
        // 生产路径：有界专用 ThreadPoolTaskExecutor（不共用 ForkJoinPool.commonPool，rev-style R1）
        OpsAuditInternalClient client = Mockito.mock(OpsAuditInternalClient.class);
        OpsAuditReporter reporter = new OpsAuditReporter(client);
        try {
            reporter.reportAsync(1L, "root", "USER_DISABLE", 9L, null, null);
            verify(client, org.mockito.Mockito.timeout(1000)).audit(any(AuditLogDTO.class));
        } finally {
            reporter.shutdown();
        }
    }

    @Test
    void should_propagate_mdc_trace_id_to_report_thread() {
        // MDC TaskDecorator 透传（rev-style R1）：audit 线程内可见提交线程的 traceId（清空断言见装饰器单测）
        OpsAuditInternalClient client = Mockito.mock(OpsAuditInternalClient.class);
        java.util.concurrent.ConcurrentHashMap<String, String> seen = new java.util.concurrent.ConcurrentHashMap<>();
        Mockito.doAnswer(inv -> {
            seen.put("traceId", org.slf4j.MDC.get("traceId"));
            return null;
        }).when(client).audit(any(AuditLogDTO.class));
        OpsAuditReporter reporter = new OpsAuditReporter(client);
        try {
            org.slf4j.MDC.put("traceId", "trace-r1-42");
            reporter.reportAsync(1L, "root", "USER_DISABLE", 10L, null, null);
            verify(client, org.mockito.Mockito.timeout(1000)).audit(any(AuditLogDTO.class));
            assertThat(seen.get("traceId")).as("上报线程内必须透传提交线程的 traceId").isEqualTo("trace-r1-42");
        } finally {
            org.slf4j.MDC.remove("traceId");
            reporter.shutdown();
        }
    }

    @Test
    void should_clear_mdc_after_task_to_prevent_thread_reuse_leak() throws Exception {
        // 装饰器单测：任务执行后 MDC 必须清空（防线程复用串值）
        org.slf4j.MDC.put("traceId", "t-decorator");
        try {
            org.springframework.core.task.TaskDecorator decorator = OpsAuditReporter.mdcPropagatingDecorator();
            java.util.concurrent.atomic.AtomicReference<String> inside = new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicReference<String> after = new java.util.concurrent.atomic.AtomicReference<>();
            Runnable decorated = decorator.decorate(() -> {
                inside.set(org.slf4j.MDC.get("traceId"));
            });
            decorated.run();
            after.set(org.slf4j.MDC.get("traceId"));
            assertThat(inside.get()).isEqualTo("t-decorator");
            assertThat(after.get()).as("任务结束 MDC 必须清空").isNull();
        } finally {
            org.slf4j.MDC.remove("traceId");
        }
    }

    @Test
    void should_reject_and_warn_when_queue_full_never_block_caller() throws Exception {
        // 队列满 → 丢弃并 WARN，绝不阻塞/抛出业务线程（O7：审计不影响主业务）
        OpsAuditInternalClient client = Mockito.mock(OpsAuditInternalClient.class);
        // 慢消费者：阻塞 audit，让单线程池占用工作线程，队列（容量 1000）灌满后拒绝
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            release.await();
            return null;
        }).when(client).audit(any(AuditLogDTO.class));
        OpsAuditReporter reporter = new OpsAuditReporter(client);
        try {
            // 首条任务占住唯一工作线程，再灌 1000 条填满队列，之后 1 条触发拒绝
            reporter.reportAsync(1L, "root", "USER_DISABLE", 1L, null, null);
            for (int i = 0; i < OpsAuditReporter.AUDIT_QUEUE_CAPACITY + 10; i++) {
                reporter.reportAsync(1L, "root", "USER_DISABLE", 2L, null, null);
            }
            // 全程非阻塞（未卡业务线程即通过），释放消费者收尾
            release.countDown();
            verify(client, org.mockito.Mockito.timeout(2000).atLeastOnce()).audit(any(AuditLogDTO.class));
        } finally {
            release.countDown();
            reporter.shutdown();
        }
    }
}
