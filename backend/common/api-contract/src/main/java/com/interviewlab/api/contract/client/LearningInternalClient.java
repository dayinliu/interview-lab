package com.interviewlab.api.contract.client;

import com.interviewlab.api.contract.dto.LearningStatsSummaryDTO;
import com.interviewlab.api.contract.dto.LearningSummaryDTO;
import com.interviewlab.api.contract.dto.LearningTrendDTO;
import com.interviewlab.api.contract.fallback.LearningInternalClientFallbackFactory;
import com.interviewlab.common.web.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * svc-learning internal 契约（05 §5.4.4 L18~L19、L21）。svc-ai 只读注入弱项摘要。
 */
@FeignClient(name = "svc-learning", contextId = "learningInternalClient", path = "/internal/learning",
        fallbackFactory = LearningInternalClientFallbackFactory.class)
public interface LearningInternalClient {

    /** L18：用户学习摘要（svc-ai 面试弱项注入）。 */
    @GetMapping("/summary")
    Result<LearningSummaryDTO> summary(@RequestParam("userId") Long userId);

    /** L19：学习统计汇总（供 svc-admin O1 聚合）。 */
    @GetMapping("/stats/summary")
    Result<LearningStatsSummaryDTO> statsSummary();

    /** L21：学习操作趋势（days ≤ 90）。 */
    @GetMapping("/stats/trend")
    Result<List<LearningTrendDTO>> statsTrend(@RequestParam("days") Integer days);
}
