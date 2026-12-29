package com.interviewlab.admin.controller;

import com.interviewlab.admin.admin.AdminGuard;
import com.interviewlab.admin.service.AuditService;
import com.interviewlab.admin.service.ConfigService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 审计检索与系统配置接口（05 §5.4.7 O4/O5/O6）。
 */
@RestController
public class OpsAdminController {

    private final AuditService auditService;
    private final ConfigService configService;

    public OpsAdminController(AuditService auditService, ConfigService configService) {
        this.auditService = auditService;
        this.configService = configService;
    }

    /** O4 审计检索：GET /audit-logs?PageReq&action?&actorId?。 */
    @GetMapping("/audit-logs")
    public Result<PageVO<AuditService.AuditLogVO>> auditLogs(@Valid PageReq pageReq,
                                                             @RequestParam(value = "action",
                                                                     required = false) String action,
                                                             @RequestParam(value = "actorId",
                                                                     required = false) Long actorId) {
        AdminGuard.requireAdmin();
        return Result.ok(auditService.page(pageReq, action, actorId));
    }

    /** O5 配置列表：GET /configs。 */
    @GetMapping("/configs")
    public Result<List<ConfigService.ConfigVO>> configs() {
        AdminGuard.requireAdmin();
        return Result.ok(configService.list());
    }

    /** O6 配置写（upsert）：PUT /configs/{key} {value} → null（写+审计同事务）。 */
    @PutMapping("/configs/{key}")
    public Result<Void> putConfig(@PathVariable("key") String key,
                                  @Valid @RequestBody ConfigValueReq req) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        configService.put(key, req.value(), actor);
        return Result.ok();
    }

    /** O6 请求体 {value}。 */
    public record ConfigValueReq(@NotBlank String value) {
    }
}
