package com.interviewlab.ai.admin;

import com.interviewlab.ai.dto.QuotaConfigReq;
import com.interviewlab.ai.dto.QuotaConfigVO;
import com.interviewlab.ai.integration.AiAuditReporter;
import com.interviewlab.ai.service.QuotaService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import com.interviewlab.common.web.BizException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * AI 管理端接口（05 §5.4.6 I13，前缀 /api/ai/admin 经网关 RoleCheck(ADMIN)
 * + 服务端 AdminGuard 双保险）。
 *
 * <p>配额配置运行时存 svc-ai 自己的 Redis 分区（一服务一库，02 §1；
 * v2_ops.sys_config 归 svc-admin），limit 快照随消耗写 ai_quota_daily
 * （「管理端改配置不影响已发额度」，04 §3.5）。管理写操作 → O7 审计上报
 * （02 §6 异步归口，失败不重试）。</p>
 */
@RestController
@RequestMapping("/admin/quota")
public class QuotaAdminController {

    private final QuotaService quotaService;
    private final AiAuditReporter auditReporter;

    public QuotaAdminController(QuotaService quotaService, AiAuditReporter auditReporter) {
        this.quotaService = quotaService;
        this.auditReporter = auditReporter;
    }

    /** I13 GET /admin/quota/config → {chatDailyLimit, interviewDailyLimit}。 */
    @GetMapping("/config")
    public Result<QuotaConfigVO> config() {
        AdminGuard.requireAdmin();
        QuotaService.QuotaConfig config = quotaService.currentConfig();
        return Result.ok(new QuotaConfigVO(config.chatDailyLimit(), config.interviewDailyLimit()));
    }

    /** I13 PUT /admin/quota/config {chatDailyLimit?, interviewDailyLimit?}（至少一项）。 */
    @PutMapping("/config")
    public Result<QuotaConfigVO> updateConfig(@Valid @RequestBody QuotaConfigReq req,
                                              HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        if (req.chatDailyLimit() == null && req.interviewDailyLimit() == null) {
            throw new BizException(ErrorCode.G0101, "chatDailyLimit / interviewDailyLimit 至少填一项");
        }
        QuotaService.QuotaConfig current = quotaService.currentConfig();
        int chat = req.chatDailyLimit() != null ? req.chatDailyLimit() : current.chatDailyLimit();
        int interview = req.interviewDailyLimit() != null
                ? req.interviewDailyLimit() : current.interviewDailyLimit();
        quotaService.saveConfig(chat, interview);
        auditReporter.reportAsync(actor, "QUOTA_CONFIG_UPDATE", "ai_quota_config", "quota",
                Map.of("chatDailyLimit", chat, "interviewDailyLimit", interview),
                clientIp(request));
        return Result.ok(new QuotaConfigVO(chat, interview));
    }

    /** 客户端 IP（网关净化后的直连地址；本地直调取 remoteAddr）。 */
    private static String clientIp(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        return remote != null ? remote : null;
    }
}
