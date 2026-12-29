package com.interviewlab.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.admin.entity.AuditLog;
import com.interviewlab.admin.mapper.AuditLogMapper;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 审计日志归口服务（05 O4 检索 / O7 异步归口，02 §6 审计最终一致）。
 *
 * <p>O7：服务间上报入库（异步单线程执行器；失败仅 WARN 不重试不回滚——
 * 上游业务已完成，审计为最终一致旁路）。actorId/actorName 从 detail JSON
 * 提取落列（O7 DTO 无 actor 字段；上报方约定 detail 首两键为 actorId/actorName，
 * svc-user/svc-bank/svc-ai AuditReporter 均同形）；detail 非法 JSON 包裹为
 * {"raw":"…"} 保证 JSON 列可入库。<b>归口队列有界</b>（rev-sec S7 修复：容量
 * {@link #AUDIT_QUEUE_CAPACITY}，洪峰满载丢弃并 WARN 计数，防 DB 慢故障时
 * 无界积压——丢弃口径与 exam/ai 有界上报范式一致）。</p>
 *
 * <p><b>O6 本服务管理写</b>：经 {@link #ingestSync} 在调用方事务内同步直插
 * （ConfigService 同事务审计，失败随业务回滚），不走异步队列。</p>
 *
 * <p>O4：分页检索（action/actorId 过滤，created_at 倒序）；
 * IMPORT_FAILED 待办口径：service=svc-bank 且 action=IMPORT_RUN 且
 * detail.errors&gt;0 且 detail.dryRun=false（真实失败批次），扫描窗
 * {@link #IMPORT_FAILED_SCAN_DAYS} 天（rev-arch F9②：全表随审计量线性劣化，
 * 待办语义取近期窗口）。</p>
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    /** 归口队列容量（有界；满载丢弃，与 exam/ai 上报范式一致）。 */
    public static final int AUDIT_QUEUE_CAPACITY = 1000;

    /** IMPORT_FAILED 待办扫描窗（天）：审计无界增长下的 O3 护栏。 */
    public static final int IMPORT_FAILED_SCAN_DAYS = 90;

    private final AuditLogMapper auditLogMapper;
    private final java.util.concurrent.Executor ingestExecutor;
    /** true = 线程池由本组件创建（生产路径），负责 @PreDestroy 生命周期关闭。 */
    private final boolean ownsExecutor;
    private final java.util.concurrent.atomic.AtomicLong discarded =
            new java.util.concurrent.atomic.AtomicLong();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @org.springframework.beans.factory.annotation.Autowired
    public AuditService(AuditLogMapper auditLogMapper) {
        org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor pool =
                new org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor();
        pool.setCorePoolSize(1);
        pool.setMaxPoolSize(1);
        pool.setQueueCapacity(AUDIT_QUEUE_CAPACITY);
        pool.setThreadNamePrefix("admin-audit-ingest");
        pool.setDaemon(true);
        pool.setRejectedExecutionHandler((r, executorPool) -> {
            long total = discarded.incrementAndGet();
            log.warn("[Audit] 归口队列满载，丢弃审计上报（O7 最终一致；累计丢弃 {}）", total);
        });
        pool.initialize();
        this.auditLogMapper = auditLogMapper;
        this.ingestExecutor = pool;
        this.ownsExecutor = true;
    }

    /** 测试可注入直跑 executor（不接管生命周期）。 */
    AuditService(AuditLogMapper auditLogMapper, java.util.concurrent.Executor ingestExecutor) {
        this.auditLogMapper = auditLogMapper;
        this.ingestExecutor = wrap(ingestExecutor);
        this.ownsExecutor = false;
    }

    private static java.util.concurrent.Executor wrap(java.util.concurrent.Executor executor) {
        if (executor instanceof java.util.concurrent.ExecutorService pool) {
            return pool;
        }
        // 直跑/自定义 executor 包装为委托池（ThreadFactory 需返回 Thread，不能直接方法引用）
        return java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(() -> executor.execute(runnable),
                    "admin-audit-ingest-delegate");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    void shutdown() {
        if (ownsExecutor && ingestExecutor
                instanceof org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor pool) {
            pool.shutdown();
        } else if (ingestExecutor instanceof java.util.concurrent.ExecutorService pool) {
            pool.shutdownNow();
        }
    }

    // ==================== O7 归口 ====================

    /**
     * O7 异步归口：校验（service/action 必填）→ 异步入库；失败不重试。
     * 同步部分仅做校验与数据组装（快速返回 null 响应），DB 写在后台线程；
     * 队列满载丢弃（handler WARN 计数，不阻断上报方）。
     */
    public void ingestAsync(AuditLogDTO entry) {
        AuditLog row = validatedRow(entry);
        try {
            CompletableFuture.runAsync(() -> {
                try {
                    auditLogMapper.insert(row);
                } catch (Exception e) {
                    // O7 契约：失败不重试（02 §6 审计最终一致）
                    log.warn("[Audit] 归口入库失败 action={} target={}（不重试）: {}",
                            row.getAction(), row.getTargetId(), e.toString());
                }
            }, ingestExecutor);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            long total = discarded.incrementAndGet();
            log.warn("[Audit] 归口任务提交被拒（池关闭/满载），丢弃 action={} 累计={}",
                    row.getAction(), total);
        }
    }

    /**
     * 本服务管理写同事务归口（O6 CONFIG_UPDATE 等）：校验 + 行组装后在调用方
     * <b>事务内</b>同步 insert——审计失败随业务写一并回滚，不留无审计的变更。
     * 异常向上抛出（与 {@link #ingestAsync} 的最终一致旁路语义不同）。
     */
    public void ingestSync(AuditLogDTO entry) {
        auditLogMapper.insert(validatedRow(entry));
    }

    /** 共享校验（service/action 必填）与行组装。 */
    private AuditLog validatedRow(AuditLogDTO entry) {
        if (entry == null || entry.service() == null || entry.service().isBlank()
                || entry.action() == null || entry.action().isBlank()) {
            throw new BizException(ErrorCode.G0101, "service / action 不能为空");
        }
        return toRow(entry);
    }

    /** DTO → 行（detail JSON 解析 actor 列；非法 JSON 包裹 raw）。 */
    AuditLog toRow(AuditLogDTO entry) {
        AuditLog row = new AuditLog();
        row.setService(entry.service());
        row.setAction(entry.action());
        row.setTargetType(entry.targetType());
        row.setTargetId(entry.targetId());
        row.setIp(entry.ip());
        String detail = entry.detail();
        if (detail == null || detail.isBlank()) {
            detail = "{}";
        }
        try {
            JsonNode root = objectMapper.readTree(detail);
            if (root.isObject()) {
                JsonNode actorId = root.get("actorId");
                if (actorId != null && actorId.canConvertToLong()) {
                    row.setActorId(actorId.asLong());
                }
                JsonNode actorName = root.get("actorName");
                if (actorName != null && !actorName.isNull()) {
                    row.setActorName(actorName.asText());
                }
                row.setDetail(detail);
            } else {
                row.setDetail(wrapRaw(detail));
            }
        } catch (Exception e) {
            row.setDetail(wrapRaw(detail));
        }
        return row;
    }

    private String wrapRaw(String detail) {
        try {
            return objectMapper.writeValueAsString(java.util.Map.of("raw", detail));
        } catch (Exception e) {
            return "{\"raw\":\"?\"}";
        }
    }

    // ==================== O4 检索 ====================

    /** 审计条目 VO（与 05 O4 出参一致；时间 yyyy-MM-dd HH:mm:ss）。 */
    public record AuditLogVO(Long id, String actorName, String service, String action,
                             String targetType, String targetId, String detail, String ip,
                             @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt) {
    }

    /** O4 分页检索。 */
    public PageVO<AuditLogVO> page(PageReq req, String action, Long actorId) {
        QueryWrapper<AuditLog> wrapper = new QueryWrapper<>();
        if (action != null && !action.isBlank()) {
            wrapper.eq("action", action);
        }
        if (actorId != null) {
            wrapper.eq("actor_id", actorId);
        }
        wrapper.orderByDesc("created_at", "id");
        Page<AuditLog> page = auditLogMapper.selectPage(new Page<>(req.getPage(), req.getSize()), wrapper);
        List<AuditLogVO> list = page.getRecords().stream()
                .map(row -> new AuditLogVO(row.getId(), row.getActorName(), row.getService(),
                        row.getAction(), row.getTargetType(), row.getTargetId(),
                        row.getDetail(), row.getIp(), row.getCreatedAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), req);
    }

    // ==================== O3 数据源 ====================

    /**
     * IMPORT_FAILED 待办计数：svc-bank 的 IMPORT_RUN 审计中
     * detail.errors &gt; 0 且 detail.dryRun = false 的条数（真实失败导入批次）；
     * 仅扫描最近 {@link #IMPORT_FAILED_SCAN_DAYS} 天（审计无界增长的 O3 护栏）。
     */
    public long countImportFailed() {
        List<AuditLog> rows = auditLogMapper.selectList(new QueryWrapper<AuditLog>()
                .eq("service", "svc-bank")
                .eq("action", "IMPORT_RUN")
                .ge("created_at", LocalDateTime.now().minusDays(IMPORT_FAILED_SCAN_DAYS)));
        long count = 0;
        for (AuditLog row : rows) {
            try {
                JsonNode detail = objectMapper.readTree(row.getDetail() == null ? "{}" : row.getDetail());
                boolean dryRun = detail.path("dryRun").asBoolean(false);
                long errors = detail.path("errors").asLong(0);
                if (!dryRun && errors > 0) {
                    count++;
                }
            } catch (Exception e) {
                log.warn("[Audit] IMPORT_RUN detail 解析失败 id={}", row.getId());
            }
        }
        return count;
    }
}
