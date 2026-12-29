package com.interviewlab.learning.internal;

import com.interviewlab.api.contract.dto.LearningStatsSummaryDTO;
import com.interviewlab.api.contract.dto.LearningSummaryDTO;
import com.interviewlab.api.contract.dto.LearningTrendDTO;
import com.interviewlab.learning.service.LearningInternalService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * svc-learning internal 接口（05 §5.4.4 L18/L19/L21，服务间档）。
 * 仅 compose 内网可达：gateway 不路由 /internal + InternalAccessFilter 双保险（02 §3.2/§6）。
 * 路径与 api-contract {@code LearningInternalClient}（path=/internal/learning）逐字一致。
 */
@RestController
@RequestMapping("/internal/learning")
public class LearningInternalController {

    private final LearningInternalService learningInternalService;

    public LearningInternalController(LearningInternalService learningInternalService) {
        this.learningInternalService = learningInternalService;
    }

    /** L18 用户学习摘要：`GET /summary?userId=`（svc-ai 面试弱项注入）。 */
    @GetMapping("/summary")
    public Result<LearningSummaryDTO> summary(@RequestParam("userId") Long userId) {
        return Result.ok(learningInternalService.summary(userId));
    }

    /** L19 学习统计汇总（svc-admin O1 数据源）。 */
    @GetMapping("/stats/summary")
    public Result<LearningStatsSummaryDTO> statsSummary() {
        return Result.ok(learningInternalService.statsSummary());
    }

    /** L21 学习操作趋势：`GET /stats/trend?days=30`（days≤90，否则 G0101）。 */
    @GetMapping("/stats/trend")
    public Result<List<LearningTrendDTO>> statsTrend(@RequestParam(value = "days",
            defaultValue = "30") Integer days) {
        return Result.ok(learningInternalService.statsTrend(days));
    }
}
