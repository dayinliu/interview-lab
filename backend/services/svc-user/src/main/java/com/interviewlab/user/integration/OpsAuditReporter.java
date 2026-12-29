package com.interviewlab.user.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.AuditLogDTO;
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
 * 异步上报、失败不重试不回滚业务（fallback 返回 G5301 降级标记仅记 WARN）。
 *
 * <p>上报跑在<b>有界专用线程池</b>（rev-style R1：不再共用 ForkJoinPool.commonPool——
 * Feign 阻塞读最长 3s（02 §6 超时），会拖饿 commonPool 上共享的并行流/CompletableFuture
 * 全局任务）：单线程串行化审计 + 有界队列（满载丢弃并 WARN，O7 语义「审计最终一致、
 * 不影响主业务」），线程池由本组件持有并负责生命周期关闭。</p>
 *
 * <p>提交时经 <b>MDC TaskDecorator 透传 traceId</b>（rev-style R1）：audit WARN/ERROR
 * 日志携带与主链路一致的 traceId（03 §5 可追溯），任务结束后清空 MDC 防线程复用串值。</p>
 *
 * <p>O7 DTO 不含 actor 字段（05 契约），操作人与动作上下文统一放 detail JSON。</p>
 */
@Component
public class OpsAuditReporter {

    private static final Logger log = LoggerFactory.getLogger(OpsAuditReporter.class);

    private static final String SERVICE_NAME = "svc-user";

    /** 上报线程池固定单线程（审计天然串行，隔离 Feign 慢故障）。 */
    private static final int POOL_SIZE = 1;

    /** 有界队列容量：满载丢弃（拒绝策略 WARN），防无界积压拖垮内存。 */
    static final int AUDIT_QUEUE_CAPACITY = 1000;

    private final OpsAuditInternalClient auditClient;
    private final Executor executor;
    /** true = 线程池由本组件创建（生产路径），负责 @PreDestroy 生命周期关闭。 */
    private final boolean ownsExecutor;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public OpsAuditReporter(OpsAuditInternalClient auditClient) {
        this.auditClient = auditClient;
        this.executor = buildAuditExecutor();
        this.ownsExecutor = true;
    }

    /** 测试可注入同线程 executor（不接管生命周期）。 */
    OpsAuditReporter(OpsAuditInternalClient auditClient, Executor executor) {
        this.auditClient = auditClient;
        this.executor = executor;
        this.ownsExecutor = false;
    }

    /**
     * 有界专用 ThreadPoolTaskExecutor：单线程 + 有界队列 + 满载丢弃并 WARN
     * （O7：审计最终一致，任何情况不阻断主业务线程）。
     */
    private static ThreadPoolTaskExecutor buildAuditExecutor() {
        ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
        pool.setCorePoolSize(POOL_SIZE);
        pool.setMaxPoolSize(POOL_SIZE);
        pool.setQueueCapacity(AUDIT_QUEUE_CAPACITY);
        pool.setThreadNamePrefix("ops-audit-");
        pool.setDaemon(true);
        pool.setTaskDecorator(mdcPropagatingDecorator());
        // 队列满 → 记 WARN 丢弃（DiscardPolicy 静默语义补日志），绝不 CallerRuns 阻塞业务线程
        pool.setRejectedExecutionHandler((r, executorPool) ->
                log.warn("[Audit] 审计队列已满（capacity={}），本次上报丢弃（最终一致）", AUDIT_QUEUE_CAPACITY));
        pool.initialize();
        return pool;
    }

    /** MDC 透传装饰器：提交线程的 MDC（traceId 等）拷贝到执行线程，跑完清空防串值。 */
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

    /** 应用关闭时停收新任务并中断在途上报（守护线程不阻断 JVM 退出）。 */
    @PreDestroy
    void shutdown() {
        if (ownsExecutor && executor instanceof ThreadPoolTaskExecutor pool) {
            pool.shutdown();
        }
    }

    /**
     * 异步上报审计条目（O7：失败仅 WARN，绝不影响主业务）。
     *
     * @param action 如 USER_DISABLE / USER_ENABLE / USER_ROLE_CHANGE / USER_RESET_PASSWORD
     * @param detail 动作上下文（自动并入 actorId/actorName）
     */
    public void reportAsync(long actorId, String actorName, String action, long targetUserId,
                            Map<String, Object> detail, String ip) {
        Map<String, Object> full = new LinkedHashMap<>();
        full.put("actorId", actorId);
        if (actorName != null) {
            full.put("actorName", actorName);
        }
        if (detail != null) {
            full.putAll(detail);
        }
        AuditLogDTO entry = new AuditLogDTO(SERVICE_NAME, action, "user", String.valueOf(targetUserId),
                toJson(full), ip);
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
