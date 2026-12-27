package com.interviewlab.api.contract.fallback;

import com.interviewlab.api.contract.client.UserInternalClient;
import com.interviewlab.api.contract.dto.UserRefDTO;
import com.interviewlab.api.contract.dto.UserStatsSummaryDTO;
import com.interviewlab.api.contract.dto.UserTrendDTO;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import java.util.List;

/** A16~A18 降级：返回 G5301 降级标记（02 §6）。 */

public class UserInternalClientFallbackFactory extends AbstractInternalClientFallbackFactory<UserInternalClient> {

    private static final Logger log = LoggerFactory.getLogger(UserInternalClientFallbackFactory.class);

    @Override
    public UserInternalClient create(Throwable cause) {
        return new UserInternalClient() {
            @Override
            public Result<List<UserRefDTO>> batchUsers(String ids) {
                return degraded(log, "A16 batchUsers(" + ids + ")", cause);
            }

            @Override
            public Result<UserStatsSummaryDTO> statsSummary() {
                return degraded(log, "A17 statsSummary", cause);
            }

            @Override
            public Result<List<UserTrendDTO>> statsTrend(Integer days) {
                return degraded(log, "A18 statsTrend(days=" + days + ")", cause);
            }
        };
    }
}
