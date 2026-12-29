package com.interviewlab.bank.integration;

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
 * <p>与 svc-user OpsAuditReporter 同构（rev-style R1 收口）：有界专用单线程池 + 满载丢弃
 * WARN + MDC TaskDecorator 透传 traceId；上报跑独立线程，Feign 慢故障不阻塞业务。</p>
 */
@Component
public class BankAuditReporter {

    private static final Logger log = LoggerFactory.getLogger(BankAuditReporter.class);

    private static final String SERVICE_NAME = "svc-bank";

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
    public BankAuditReporter(OpsAuditInternalClient auditClient) {
        this.auditClient = auditClient;
        this.executor = buildAuditExecutor();
        this.ownsExecutor = true;
    }

    /** 测试可注入同线程 executor（不接管生命周期）。 */
    BankAuditReporter(OpsAuditInternalClient auditClient, Executor executor) {
        this.auditClient = auditClient;
        this.executor = executor;
        this.ownsExecutor = false;
    }

    private static ThreadPoolTaskExecutor buildAuditExecutor() {
        ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
        pool.setCorePoolSize(POOL_SIZE);
        pool.setMaxPoolSize(POOL_SIZE);
        pool.setQueueCapacity(AUDIT_QUEUE_CAPACITY);
        pool.setThreadNamePrefix("bank-audit-");
        pool.setDaemon(true);
        pool.setTaskDecorator(mdcPropagatingDecorator());
        // 队列满 → WARN 丢弃（O7：审计最终一致，绝不阻塞业务线程）
        pool.setRejectedExecutionHandler((r, executorPool) ->
                log.warn("[Audit] 审计队列已满（capacity={}），本次上报丢弃（最终一致）", AUDIT_QUEUE_CAPACITY));
        pool.initialize();
        return pool;
    }

    /** MDC 透传装饰器：traceId 跨线程携带（03 §5 可追溯），跑完清空防串值。 */
    static TaskDecorator mdcPropagatingDecorator() {
        return delegate -> {
            Map<String, String> context = MDC.getCopyOfContextMap();
            return () -> {
                if (context == null) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(context);
                }
                try {
                    delegate.run();
                } finally {
                    MDC.clear();
                }
            };
        };
    }

    @PreDestroy
    void shutdown() {
        if (ownsExecutor && executor instanceof ThreadPoolTaskExecutor pool) {
            pool.shutdown();
        }
    }

    /**
     * 异步上报审计条目（O7：失败仅 WARN，绝不影响主业务）。
     * O7 DTO 不含 actor 字段（05 契约），操作人与动作上下文统一放 detail JSON。
     *
     * @param action 如 QUESTION_CREATE / QUESTION_UPDATE / QUESTION_STATUS / QUESTION_DELETE
     */
    public void reportAsync(UserPrincipal actor, String action, long targetQuestionId,
                            Map<String, Object> detail, String ip) {
        reportAsync(actor, action, "question", targetQuestionId, detail, ip);
    }

    /**
     * 通用异步上报（02 §6 管理写操作归口；B18 导入 / B22 质检处理 / B23~B30 体系·路线·题单
     * 写操作与 QUESTION_* 同管道，M2 收口服务内自一致——01 §8 100% 覆盖在 M6 复核）。
     *
     * @param targetType 04 audit_log.target_type（question/import_batch/qc_issue/position/
     *                   category/knowledge/tag/route/route_stage/collection/collection_item）
     * @param targetId   目标主键
     */
    public void reportAsync(UserPrincipal actor, String action, String targetType, long targetId,
                            Map<String, Object> detail, String ip) {
        Map<String, Object> full = new LinkedHashMap<>();
        if (actor != null) {
            full.put("actorId", actor.userId());
            if (actor.username() != null) {
                full.put("actorName", actor.username());
            }
        }
        if (detail != null) {
            full.putAll(detail);
        }
        AuditLogDTO entry = new AuditLogDTO(SERVICE_NAME, action, targetType,
                String.valueOf(targetId), toJson(full), ip);
        CompletableFuture.runAsync(() -> report(entry), executor);
    }

    private void report(AuditLogDTO entry) {
        try {
            auditClient.audit(entry);
        } catch (Exception e) {
            // Feign 异常/降级：审计最终一致，失败不重试（02 §6）
            log.warn("[Audit] 审计上报失败 action={} target={}（服务暂不可达，最终一致）",
                    entry.action(), entry.targetId());
        }
    }

    private String toJson(Map<String, Object> detail) {
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (Exception e) {
            return "{}";
        }
    }
}
