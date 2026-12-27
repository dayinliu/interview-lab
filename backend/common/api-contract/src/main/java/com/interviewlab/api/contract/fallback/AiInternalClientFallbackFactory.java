package com.interviewlab.api.contract.fallback;

import com.interviewlab.api.contract.client.AiInternalClient;
import com.interviewlab.api.contract.dto.AiStatsSummaryDTO;
import com.interviewlab.api.contract.dto.AiTrendDTO;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import java.util.List;

/** I14/I15 降级。 */

public class AiInternalClientFallbackFactory extends AbstractInternalClientFallbackFactory<AiInternalClient> {

    private static final Logger log = LoggerFactory.getLogger(AiInternalClientFallbackFactory.class);

    @Override
    public AiInternalClient create(Throwable cause) {
        return new AiInternalClient() {
            @Override
            public Result<AiStatsSummaryDTO> statsSummary() {
                return degraded(log, "I14 statsSummary", cause);
            }

            @Override
            public Result<List<AiTrendDTO>> statsTrend(Integer days) {
                return degraded(log, "I15 statsTrend(days=" + days + ")", cause);
            }
        };
    }
}
