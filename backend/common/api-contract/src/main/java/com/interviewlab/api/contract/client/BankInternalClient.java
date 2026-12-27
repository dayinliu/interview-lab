package com.interviewlab.api.contract.client;

import com.interviewlab.api.contract.dto.BankStatsSummaryDTO;
import com.interviewlab.api.contract.dto.BankTrendDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.api.contract.fallback.BankInternalClientFallbackFactory;
import com.interviewlab.common.web.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * svc-bank internal 契约（05 §5.4.2 B31~B34）。
 * learning/exam/ai 只读拉取题目快照（02 §8 无环图：bank 是被依赖底层，永不回调他人）。
 */
@FeignClient(name = "svc-bank", contextId = "bankInternalClient", path = "/internal/bank",
        fallbackFactory = BankInternalClientFallbackFactory.class)
public interface BankInternalClient {

    /** B31：题目快照批量。 */
    @GetMapping("/questions/batch")
    Result<List<QuestionSnapDTO>> questionsBatch(@RequestParam("ids") String ids);

    /** B32：随机抽样（不足时返回全部，调用方按返回数量兜底）。 */
    @GetMapping("/questions/sample")
    Result<List<QuestionSnapDTO>> questionsSample(@RequestParam("position") String position,
                                                  @RequestParam(value = "categoryId", required = false) Long categoryId,
                                                  @RequestParam(value = "difficulty", required = false) Integer difficulty,
                                                  @RequestParam("count") Integer count);

    /** B33：题库统计汇总（供 svc-admin O1 聚合）。 */
    @GetMapping("/stats/summary")
    Result<BankStatsSummaryDTO> statsSummary();

    /** B34：新增题目趋势（days ≤ 90）。 */
    @GetMapping("/stats/trend")
    Result<List<BankTrendDTO>> statsTrend(@RequestParam("days") Integer days);
}
