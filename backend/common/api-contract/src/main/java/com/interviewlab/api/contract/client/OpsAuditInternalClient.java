package com.interviewlab.api.contract.client;

import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.api.contract.fallback.OpsAuditInternalClientFallbackFactory;
import com.interviewlab.common.web.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * svc-admin internal 契约（05 §5.4.7 O7）：审计日志归口。
 * 各服务管理写操作后 @Async 上报，失败仅告警不重试、不回滚业务（02 §6 审计最终一致）。
 */
@FeignClient(name = "svc-admin", contextId = "opsAuditInternalClient", path = "/internal/ops",
        fallbackFactory = OpsAuditInternalClientFallbackFactory.class)
public interface OpsAuditInternalClient {

    /** O7：异步归口审计上报（失败不重试）。 */
    @PostMapping("/audit")
    Result<Void> audit(AuditLogDTO entry);
}
