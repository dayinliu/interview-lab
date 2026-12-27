package com.interviewlab.api.contract.client;

import com.interviewlab.api.contract.dto.UserRefDTO;
import com.interviewlab.api.contract.dto.UserStatsSummaryDTO;
import com.interviewlab.api.contract.dto.UserTrendDTO;
import com.interviewlab.api.contract.fallback.UserInternalClientFallbackFactory;
import com.interviewlab.common.web.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * svc-user internal 契约（05 §5.4.1 A16~A18）。仅 svc-admin 聚合使用。
 */
@FeignClient(name = "svc-user", contextId = "userInternalClient", path = "/internal/user",
        fallbackFactory = UserInternalClientFallbackFactory.class)
public interface UserInternalClient {

    /** A16：批量查用户（ids 逗号分隔）。 */
    @GetMapping("/users/batch")
    Result<List<UserRefDTO>> batchUsers(@RequestParam("ids") String ids);

    /** A17：用户统计汇总（供 svc-admin O1 聚合）。 */
    @GetMapping("/stats/summary")
    Result<UserStatsSummaryDTO> statsSummary();

    /** A18：新增用户趋势（days ≤ 90）。 */
    @GetMapping("/stats/trend")
    Result<List<UserTrendDTO>> statsTrend(@RequestParam("days") Integer days);
}
