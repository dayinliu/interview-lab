package com.interviewlab.api.contract.client;

import com.interviewlab.api.contract.dto.ExamStatsSummaryDTO;
import com.interviewlab.api.contract.dto.ExamTrendDTO;
import com.interviewlab.api.contract.fallback.ExamInternalClientFallbackFactory;
import com.interviewlab.common.web.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * svc-exam internal 契约（05 §5.4.5 E13~E14）。仅 svc-admin 聚合使用。
 */
@FeignClient(name = "svc-exam", contextId = "examInternalClient", path = "/internal/exam",
        fallbackFactory = ExamInternalClientFallbackFactory.class)
public interface ExamInternalClient {

    /** E13：考试统计汇总（供 svc-admin O1 聚合）。 */
    @GetMapping("/stats/summary")
    Result<ExamStatsSummaryDTO> statsSummary();

    /** E14：考试趋势（days ≤ 90）。 */
    @GetMapping("/stats/trend")
    Result<List<ExamTrendDTO>> statsTrend(@RequestParam("days") Integer days);
}
