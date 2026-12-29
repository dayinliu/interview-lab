package com.interviewlab.admin.internal;

import com.interviewlab.admin.service.AuditService;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * svc-admin internal 接口（05 §5.4.7 O7 审计归口，服务间档）。
 * 仅 compose 内网可达：gateway 不路由 /internal + InternalAccessFilter 双保险（02 §3.2/§6）。
 * 路径与 api-contract {@code OpsAuditInternalClient}（path=/internal/ops）逐字一致。
 */
@RestController
@RequestMapping("/internal/ops")
public class OpsInternalController {

    private final AuditService auditService;

    public OpsInternalController(AuditService auditService) {
        this.auditService = auditService;
    }

    /** O7 异步归口审计上报（失败不重试）：POST /audit → null。 */
    @PostMapping("/audit")
    public Result<Void> audit(@RequestBody AuditLogDTO entry) {
        auditService.ingestAsync(entry);
        return Result.ok();
    }
}
