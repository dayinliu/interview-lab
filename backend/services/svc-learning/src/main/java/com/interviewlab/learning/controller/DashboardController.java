package com.interviewlab.learning.controller;

import com.interviewlab.learning.dto.DashboardVO;
import com.interviewlab.learning.dto.WorkbenchVO;
import com.interviewlab.learning.service.CurrentUser;
import com.interviewlab.learning.service.DashboardService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仪表盘与工作台（05 §5.4.4 L16/L17，登录档；P1 图表唯一数据源，前端不二次计算）。
 */
@RestController
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** L16 学习仪表盘（heatmap 90d / trend 30d / categoryRadar）。 */
    @GetMapping("/dashboard")
    public Result<DashboardVO> dashboard() {
        long userId = CurrentUser.requireUserId();
        return Result.ok(dashboardService.dashboard(userId));
    }

    /** L17 工作台（P0，修复 1.0 D6）。 */
    @GetMapping("/workbench")
    public Result<WorkbenchVO> workbench() {
        long userId = CurrentUser.requireUserId();
        return Result.ok(dashboardService.workbench(userId));
    }
}
