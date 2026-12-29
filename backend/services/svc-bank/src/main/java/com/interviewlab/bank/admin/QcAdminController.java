package com.interviewlab.bank.admin;

import com.interviewlab.bank.controller.HttpRequests;
import com.interviewlab.bank.dto.QcHandleReq;
import com.interviewlab.bank.dto.QcIssueVO;
import com.interviewlab.bank.integration.BankAuditReporter;
import com.interviewlab.bank.service.QcIssueService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 质检工作台（05 §5.4.2 B21/B22，ADMIN 档；机检问题清单与处理流转）。
 * B22 处理为管理写操作：异步归口审计（02 §6），失败降级不回滚业务（rev N2 收口）。
 */
@RestController
@RequestMapping("/admin/qc")
public class QcAdminController {

    private final QcIssueService qcIssueService;
    private final BankAuditReporter auditReporter;

    public QcAdminController(QcIssueService qcIssueService, BankAuditReporter auditReporter) {
        this.qcIssueService = qcIssueService;
        this.auditReporter = auditReporter;
    }

    /** B21 问题分页：`PageReq&severity&status&rule`（默认待处理按严重度倒序）。 */
    @GetMapping("/issues")
    public Result<PageVO<QcIssueVO>> issues(@Valid PageReq pageReq,
                                            @RequestParam(required = false) Integer severity,
                                            @RequestParam(required = false) Integer status,
                                            @RequestParam(required = false) String rule) {
        AdminGuard.requireAdmin();
        return Result.ok(qcIssueService.page(pageReq, severity, status, rule));
    }

    /** B22 处理：{status:1|2}（已修复/已忽略）→ 质检分重算；异步审计 QC_HANDLE。 */
    @PutMapping("/issues/{id}")
    public Result<Void> handle(@PathVariable long id, @Valid @RequestBody QcHandleReq req,
                               HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        qcIssueService.handle(id, req, actor.userId());
        auditReporter.reportAsync(actor, "QC_HANDLE", "qc_issue", id,
                Map.of("handleStatus", req.status() == 1 ? "fixed" : "ignored"),
                HttpRequests.clientIp(request));
        return Result.ok();
    }
}
