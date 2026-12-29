package com.interviewlab.ai.internal;

import com.interviewlab.api.contract.dto.AiStatsSummaryDTO;
import com.interviewlab.api.contract.dto.AiTrendDTO;
import com.interviewlab.ai.service.AiStatsService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * svc-ai internal 接口（05 §5.4.6 I14~I15，服务间档）。
 * 仅 compose 内网可达：gateway 不路由 /internal + InternalAccessFilter 双保险（02 §3.2/§6）。
 * 路径与 api-contract {@code AiInternalClient}（path=/internal/ai）逐字一致。
 */
@RestController
@RequestMapping("/internal/ai")
public class AiInternalController {

    private final AiStatsService statsService;

    public AiInternalController(AiStatsService statsService) {
        this.statsService = statsService;
    }

    /** I14 AI 统计汇总：GET /stats/summary（svc-admin O1 数据源）。 */
    @GetMapping("/stats/summary")
    public Result<AiStatsSummaryDTO> statsSummary() {
        return Result.ok(statsService.statsSummary());
    }

    /** I15 AI 调用趋势：GET /stats/trend?days=30（days≤90，否则 G0101）。 */
    @GetMapping("/stats/trend")
    public Result<List<AiTrendDTO>> statsTrend(@RequestParam(value = "days", defaultValue = "30")
                                               Integer days) {
        return Result.ok(statsService.statsTrend(days));
    }
}
