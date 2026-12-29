package com.interviewlab.bank.internal;

import com.interviewlab.api.contract.dto.BankStatsSummaryDTO;
import com.interviewlab.api.contract.dto.BankTrendDTO;
import com.interviewlab.api.contract.dto.QuestionSampleResult;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.bank.service.BankInternalService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * svc-bank internal 接口（05 §5.4.2 B31~B34，服务间档）。
 * 仅 compose 内网可达：gateway 不路由 /internal + InternalAccessFilter 双保险（02 §3.2/§6）。
 * 路径与 api-contract {@code BankInternalClient}（path=/internal/bank）逐字一致。
 * B32「不足时返回全部并附 short=true」以专用响应 {@link QuestionSampleResult} 承载：
 * envelope 形制不变、data 仍为快照数组（旧客户端零改动兼容），顶层显式输出
 * short 布尔标志（含空结果恒存在）——svc-exam 组卷无需再按 len&lt;count 自行推断。
 */
@RestController
@RequestMapping("/internal/bank")
public class BankInternalController {

    private final BankInternalService bankInternalService;

    public BankInternalController(BankInternalService bankInternalService) {
        this.bankInternalService = bankInternalService;
    }

    /** B31 题目快照批量：`GET /questions/batch?ids=` → List&lt;QuestionSnapDTO&gt;。 */
    @GetMapping("/questions/batch")
    public Result<List<QuestionSnapDTO>> questionsBatch(@RequestParam("ids") String ids) {
        return Result.ok(bankInternalService.questionsBatch(ids));
    }

    /** B32 随机抽样：`GET /questions/sample?position=&categoryId?&difficulty?&count=`（专用响应含 short）。 */
    @GetMapping("/questions/sample")
    public QuestionSampleResult questionsSample(@RequestParam("position") String position,
                                                @RequestParam(value = "categoryId",
                                                        required = false) Long categoryId,
                                                @RequestParam(value = "difficulty",
                                                        required = false) Integer difficulty,
                                                @RequestParam("count") Integer count) {
        BankInternalService.SampleResult result =
                bankInternalService.questionsSample(position, categoryId, difficulty, count);
        return QuestionSampleResult.ok(result.items(), result.shortResult());
    }

    /** B33 题库统计汇总（svc-admin O1 数据源）。 */
    @GetMapping("/stats/summary")
    public Result<BankStatsSummaryDTO> statsSummary() {
        return Result.ok(bankInternalService.statsSummary());
    }

    /** B34 新增题目趋势：`GET /stats/trend?days=30`（days≤90，否则 G0101）。 */
    @GetMapping("/stats/trend")
    public Result<List<BankTrendDTO>> statsTrend(@RequestParam(value = "days", defaultValue = "30")
                                                 Integer days) {
        return Result.ok(bankInternalService.statsTrend(days));
    }
}
