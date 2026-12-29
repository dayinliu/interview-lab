package com.interviewlab.admin.controller;

import com.interviewlab.admin.admin.AdminGuard;
import com.interviewlab.admin.service.AuditService;
import com.interviewlab.admin.service.DashboardCache;
import com.interviewlab.admin.service.DashboardService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 驾驶舱接口（05 §5.4.7 O1/O2/O3，前缀 /api/admin 经网关 StripPrefix=2 +
 * RoleCheck(ADMIN)，服务端 AdminGuard 二次校验）。
 */
@RestController
public class DashboardController {

    private final DashboardService dashboardService;
    private final AuditService auditService;
    private final DashboardCache cache;

    public DashboardController(DashboardService dashboardService, AuditService auditService,
                               DashboardCache cache) {
        this.dashboardService = dashboardService;
        this.auditService = auditService;
        this.cache = cache;
    }

    /** O1 六卡指标：GET /dashboard/overview（六指标并发聚合）。 */
    @GetMapping("/dashboard/overview")
    public Result<DashboardService.DashboardOverviewVO> overview() {
        AdminGuard.requireAdmin();
        return Result.ok(cache.load("overview",
                new com.fasterxml.jackson.core.type.TypeReference<DashboardService.DashboardOverviewVO>() {
                },
                dashboardService::overview));
    }

    /** O2 五服务趋势合并：GET /dashboard/trend?days=30（days≤90 否则 G0101；缺失日补 0）。 */
    @GetMapping("/dashboard/trend")
    public Result<List<DashboardService.TrendPointVO>> trend(
            @RequestParam(value = "days", required = false) Integer days) {
        AdminGuard.requireAdmin();
        int resolved = days == null ? DashboardService.TREND_DAYS_DEFAULT : days;
        return Result.ok(cache.load("trend:" + resolved,
                new com.fasterxml.jackson.core.type.TypeReference<List<DashboardService.TrendPointVO>>() {
                },
                () -> dashboardService.trend(days)));
    }

    /** O3 待办：GET /dashboard/todos → QC_BLOCKING / IMPORT_FAILED / DRAFT_PENDING。 */
    @GetMapping("/dashboard/todos")
    public Result<List<DashboardService.TodoVO>> todos() {
        AdminGuard.requireAdmin();
        long[] bank = dashboardService.bankTodoCounters();
        List<DashboardService.TodoVO> todos = List.of(
                new DashboardService.TodoVO("QC_BLOCKING", bank[0]),
                new DashboardService.TodoVO("IMPORT_FAILED", auditService.countImportFailed()),
                new DashboardService.TodoVO("DRAFT_PENDING", bank[1]));
        return Result.ok(todos);
    }
}
