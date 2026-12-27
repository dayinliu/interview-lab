package com.interviewlab.api.contract.client;

import com.interviewlab.api.contract.dto.AiStatsSummaryDTO;
import com.interviewlab.api.contract.dto.AiTrendDTO;
import com.interviewlab.api.contract.fallback.AiInternalClientFallbackFactory;
import com.interviewlab.common.web.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * svc-ai internal 契约（05 §5.4.6 I14~I15）。仅 svc-admin 聚合使用。
 */
@FeignClient(name = "svc-ai", contextId = "aiInternalClient", path = "/internal/ai",
        fallbackFactory = AiInternalClientFallbackFactory.class)
public interface AiInternalClient {

    /** I14：AI 统计汇总（供 svc-admin O1 聚合）。 */
    @GetMapping("/stats/summary")
    Result<AiStatsSummaryDTO> statsSummary();

    /** I15：AI 调用趋势（days ≤ 90）。 */
    @GetMapping("/stats/trend")
    Result<List<AiTrendDTO>> statsTrend(@RequestParam("days") Integer days);
}
