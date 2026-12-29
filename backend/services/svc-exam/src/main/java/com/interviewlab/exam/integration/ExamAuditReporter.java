package com.interviewlab.exam.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.security.UserPrincipal;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 管理操作审计上报（02 §6 / 05 O7）：经 api-contract Feign 归口 svc-admin，
 * 异步上报、失败不重试不回滚业务（审计最终一致）。
 *
 * <p>与 svc-bank/svc-user 同构：有界专用单线程池 + 满载丢弃 WARN +
 * MDC TaskDecorator 透传 traceId；上报跑独立线程，Feign 慢故障不阻塞业务。</p>
 */
@Component
public class ExamAuditReporter {

    private static final Logger log = LoggerFactory.getLogger(ExamAuditReporter.class);

    private static final String SERVICE_NAME = "svc-exam";

    /** 上报线程池固定单线程（审计天然串行，隔离 Feign 慢故障）。 */
    private static final int POOL_SIZE = 1;

    /** 有界队列容量：满载丢弃（拒绝策略 WARN）。 */
    static final int AUDIT_QUEUE_CAPACITY = 1000;

    private final OpsAuditInternalClient auditClient;
    private final Executor executor;
    /** true = 线程池由本组件创建（生产路径），负责 @PreDestroy 生命周期关闭。 */
    private final boolean ownsExecutor;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public ExamAuditReporter(OpsAuditInternalClient auditClient) {
        this.auditClient = auditClient;
        this.executor = buildAuditExecutor();
        this.ownsExecutor = true;
    }

    /** 测试可注入同线程 executor（不接管生命周期）。 */
    ExamAuditReporter(OpsAuditInternalClient auditClient, Executor executor) {
        this.auditClient = auditClient;
        this.executor = executor;
        this.ownsExecutor = false;
    }

    /** 有界专用 ThreadPoolTaskExecutor：单线程 + 有界队列 + 满载丢弃并 WARN。 */
    private static ThreadPoolTaskExecutor buildAuditExecutor() {
        ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
        pool.setCorePoolSize(POOL_SIZE);
        pool.setMaxPoolSize(POOL_SIZE);
        pool.setQueueCapacity(AUDIT_QUEUE_CAPACITY);
        pool.setThreadNamePrefix("exam-audit-");
        pool.setDaemon(true);
        pool.setTaskDecorator(mdcPropagatingDecorator());
        pool.setRejectedExecutionHandler((r, executorPool) ->
                log.warn("[exam-audit] 队列满载，丢弃审计上报（O7 最终一致，不阻断业务）"));
        pool.initialize();
        return pool;
    }

    private static TaskDecorator mdcPropagatingDecorator() {
        return runnable -> {
            String traceId = MDC.get("traceId");
            return () -> {
                if (traceId != null) {
                    MDC.put("traceId", traceId);
                }
                try {
                    runnable.run();
                } finally {
                    MDC.remove("traceId");
                }
            };
        };
    }

    /**
     * 异步上报管理写操作（失败仅 WARN，不重试不回滚）。
     *
     * @param actor       操作人（网关透传身份；可为 null = 系统动作）
     * @param action      动作码（PAPER_CREATE/PAPER_UPDATE/PAPER_REGENERATE/PAPER_STATUS/PAPER_DELETE）
     * @param targetId    试卷 id
     * @param detail      动作上下文（序列化进 detail JSON）
     * @param ip          操作端 IP（可空）
     */
    public void reportAsync(UserPrincipal actor, String action, long targetId,
                            Map<String, Object> detail, String ip) {
        Map<String, Object> full = new LinkedHashMap<>();
        if (actor != null) {
            full.put("actorId", actor.userId());
            full.put("actorName", actor.username());
        }
        if (detail != null) {
            full.putAll(detail);
        }
        AuditLogDTO entry = new AuditLogDTO(SERVICE_NAME, action, "exam_paper",
                String.valueOf(targetId), toJson(full), ip);
        CompletableFuture.runAsync(() -> report(entry), executor);
    }

    private void report(AuditLogDTO entry) {
        try {
            auditClient.audit(entry);
        } catch (Exception e) {
            log.warn("[exam-audit] 上报失败（不重试）: action={}, targetId={}, cause={}",
                    entry.action(), entry.targetId(), e.getMessage());
        }
    }

    private String toJson(Map<String, Object> detail) {
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (Exception e) {
            return "{}";
        }
    }

    @PreDestroy
    void shutdown() {
        if (ownsExecutor && executor instanceof ThreadPoolTaskExecutor pool) {
            pool.shutdown();
        }
    }
}
