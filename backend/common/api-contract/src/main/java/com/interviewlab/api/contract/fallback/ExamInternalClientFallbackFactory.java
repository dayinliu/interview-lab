package com.interviewlab.api.contract.fallback;

import com.interviewlab.api.contract.client.ExamInternalClient;
import com.interviewlab.api.contract.dto.ExamStatsSummaryDTO;
import com.interviewlab.api.contract.dto.ExamTrendDTO;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import java.util.List;

/** E13/E14 降级。 */

public class ExamInternalClientFallbackFactory extends AbstractInternalClientFallbackFactory<ExamInternalClient> {

    private static final Logger log = LoggerFactory.getLogger(ExamInternalClientFallbackFactory.class);

    @Override
    public ExamInternalClient create(Throwable cause) {
        return new ExamInternalClient() {
            @Override
            public Result<ExamStatsSummaryDTO> statsSummary() {
                return degraded(log, "E13 statsSummary", cause);
            }

            @Override
            public Result<List<ExamTrendDTO>> statsTrend(Integer days) {
                return degraded(log, "E14 statsTrend(days=" + days + ")", cause);
            }
        };
    }
}
