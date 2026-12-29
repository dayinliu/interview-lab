package com.interviewlab.exam.internal;

import com.interviewlab.api.contract.dto.ExamStatsSummaryDTO;
import com.interviewlab.api.contract.dto.ExamTrendDTO;
import com.interviewlab.exam.service.ExamInternalService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * svc-exam internal 接口（05 §5.4.5 E13/E14，服务间档）。
 * 仅 compose 内网可达：gateway 不路由 /internal + InternalAccessFilter 双保险（02 §3.2/§6）。
 * 路径与 api-contract {@code ExamInternalClient}（path=/internal/exam）逐字一致。
 */
@RestController
@RequestMapping("/internal/exam")
public class ExamInternalController {

    private final ExamInternalService examInternalService;

    public ExamInternalController(ExamInternalService examInternalService) {
        this.examInternalService = examInternalService;
    }

    /** E13 考试统计汇总（svc-admin O1 数据源）。 */
    @GetMapping("/stats/summary")
    public Result<ExamStatsSummaryDTO> statsSummary() {
        return Result.ok(examInternalService.statsSummary());
    }

    /** E14 考试趋势：`GET /stats/trend?days=30`（days≤90，否则 G0101）。 */
    @GetMapping("/stats/trend")
    public Result<List<ExamTrendDTO>> statsTrend(@RequestParam(value = "days",
            defaultValue = "30") Integer days) {
        return Result.ok(examInternalService.statsTrend(days));
    }
}
