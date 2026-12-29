package com.interviewlab.user.internal;

import com.interviewlab.api.contract.dto.UserRefDTO;
import com.interviewlab.api.contract.dto.UserStatsSummaryDTO;
import com.interviewlab.api.contract.dto.UserTrendDTO;
import com.interviewlab.common.web.Result;
import com.interviewlab.user.service.UserInternalService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * svc-user internal 接口（05 §5.4.1 A16~A18，服务间档）。
 * 仅 compose 内网可达：gateway 不路由 /internal + InternalAccessFilter 双保险（02 §3.2/§6）。
 * 路径与 api-contract {@code UserInternalClient}（path=/internal/user）逐字一致。
 */
@RestController
@RequestMapping("/internal/user")
public class UserInternalController {

    private final UserInternalService userInternalService;

    public UserInternalController(UserInternalService userInternalService) {
        this.userInternalService = userInternalService;
    }

    /** A16 批量查用户：`GET /users/batch?ids=` → `List<UserRef>`。 */
    @GetMapping("/users/batch")
    public Result<List<UserRefDTO>> batchUsers(@RequestParam("ids") String ids) {
        return Result.ok(userInternalService.batchUsers(ids));
    }

    /** A17 用户统计汇总（svc-admin O1 数据源）。 */
    @GetMapping("/stats/summary")
    public Result<UserStatsSummaryDTO> statsSummary() {
        return Result.ok(userInternalService.statsSummary());
    }

    /** A18 新增用户趋势：`GET /stats/trend?days=30`（days≤90，否则 G0101）。 */
    @GetMapping("/stats/trend")
    public Result<List<UserTrendDTO>> statsTrend(@RequestParam(value = "days", defaultValue = "30") Integer days) {
        return Result.ok(userInternalService.statsTrend(days));
    }
}
