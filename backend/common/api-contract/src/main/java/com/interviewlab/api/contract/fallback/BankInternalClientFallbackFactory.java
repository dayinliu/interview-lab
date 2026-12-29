package com.interviewlab.api.contract.fallback;

import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.dto.BankStatsSummaryDTO;
import com.interviewlab.api.contract.dto.RouteSnapDTO;
import com.interviewlab.api.contract.dto.PositionSnapDTO;
import com.interviewlab.api.contract.dto.QuestionBriefDTO;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.api.contract.dto.BankTrendDTO;
import com.interviewlab.api.contract.dto.QuestionSampleResult;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import java.util.List;

/**
 * B31~B34 降级。核心链路（learning→bank 快照批量）降级时调用方应回落本地快照冗余字段
 * （02 §6），本 fallback 仅返回 G5301 降级标记。
 */

public class BankInternalClientFallbackFactory extends AbstractInternalClientFallbackFactory<BankInternalClient> {

    private static final Logger log = LoggerFactory.getLogger(BankInternalClientFallbackFactory.class);

    @Override
    public BankInternalClient create(Throwable cause) {
        return new BankInternalClient() {
            @Override
            public Result<List<RouteSnapDTO>> routesBatch(String ids) {
                return degraded(log, "routesBatch", cause);
            }

            @Override
            public Result<List<PositionSnapDTO>> positions() {
                return degraded(log, "positions", cause);
            }

            @Override
            public Result<PageVO<QuestionBriefDTO>> questionBriefs(String position, String category, Integer page, Integer size) {
                return degraded(log, "questionBriefs", cause);
            }

            @Override
            public Result<List<QuestionSnapDTO>> questionsBatch(String ids) {
                return degraded(log, "B31 questionsBatch(" + ids + ")", cause);
            }

            @Override
            public QuestionSampleResult questionsSample(String position, Long categoryId,
                                                        Integer difficulty, Integer count) {
                log.warn("[Feign 降级] op={}, cause={}",
                        "B32 questionsSample(position=" + position + ",count=" + count + ")",
                        cause != null ? cause.getClass().getSimpleName() + ": " + cause.getMessage() : "unknown");
                return QuestionSampleResult.fail(ErrorCode.G5301);
            }

            @Override
            public Result<BankStatsSummaryDTO> statsSummary() {
                return degraded(log, "B33 statsSummary", cause);
            }

            @Override
            public Result<List<BankTrendDTO>> statsTrend(Integer days) {
                return degraded(log, "B34 statsTrend(days=" + days + ")", cause);
            }
        };
    }
}
