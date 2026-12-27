package com.interviewlab.api.contract.fallback;

import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.dto.LearningStatsSummaryDTO;
import com.interviewlab.api.contract.dto.LearningSummaryDTO;
import com.interviewlab.api.contract.dto.LearningTrendDTO;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import java.util.List;

/** L18/L19/L21 降级：svc-ai 面试无弱项摘要时按通用问题继续（02 §6 可降）。 */

public class LearningInternalClientFallbackFactory extends AbstractInternalClientFallbackFactory<LearningInternalClient> {

    private static final Logger log = LoggerFactory.getLogger(LearningInternalClientFallbackFactory.class);

    @Override
    public LearningInternalClient create(Throwable cause) {
        return new LearningInternalClient() {
            @Override
            public Result<LearningSummaryDTO> summary(Long userId) {
                return degraded(log, "L18 summary(userId=" + userId + ")", cause);
            }

            @Override
            public Result<LearningStatsSummaryDTO> statsSummary() {
                return degraded(log, "L19 statsSummary", cause);
            }

            @Override
            public Result<List<LearningTrendDTO>> statsTrend(Integer days) {
                return degraded(log, "L21 statsTrend(days=" + days + ")", cause);
            }
        };
    }
}
