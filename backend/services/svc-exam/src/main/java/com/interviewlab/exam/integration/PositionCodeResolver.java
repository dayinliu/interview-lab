package com.interviewlab.exam.integration;

import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.dto.PositionSnapDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 岗位 id → code 解析（E10/E12 组卷需 position code 调 B32 抽样）。
 *
 * <p><b>契约缺口已关闭（2026-12-29 Lead 增补 positions()）</b>：经
 * {@code GET /internal/bank/positions} 实时解析，静态映射已移除。
 * 降级语义（明确区分，fail-closed 绝不猜 code 抽题）：</p>
 * <ul>
 *   <li>bank 降级/失败（fallback G5301 envelope 或硬异常）→ <b>503 G5301</b>
 *       （题库服务暂不可用，重试即可）；</li>
 *   <li>岗位不存在或未上架（status≠1）→ <b>400 E1101</b>（组卷配置不合法）。</li>
 * </ul>
 */
@Component
public class PositionCodeResolver {

    private static final Logger log = LoggerFactory.getLogger(PositionCodeResolver.class);

    private final BankInternalClient bankInternalClient;

    public PositionCodeResolver(BankInternalClient bankInternalClient) {
        this.bankInternalClient = bankInternalClient;
    }

    /** 解析岗位 code；岗位缺失/未上架 → E1101；bank 降级 → G5301。 */
    public String requireCode(long positionId) {
        Result<List<PositionSnapDTO>> resp;
        try {
            resp = bankInternalClient.positions();
        } catch (Exception e) {
            log.warn("[exam] positions 调用异常（fail-fast）: {}", e.getMessage());
            throw new BizException(ErrorCode.G5301);
        }
        if (resp == null || !resp.isSuccess()) {
            log.warn("[exam] positions 降级/失败（fail-fast）: code={}",
                    resp != null ? resp.getCode() : "null");
            throw new BizException(ErrorCode.G5301);
        }
        if (resp.getData() != null) {
            for (PositionSnapDTO position : resp.getData()) {
                if (positionId == (position.id() == null ? -1L : position.id())) {
                    if (position.code() == null || position.code().isBlank()
                            || !Integer.valueOf(1).equals(position.status())) {
                        throw new BizException(ErrorCode.E1101,
                                "岗位不可用（positionId=" + positionId + "）：不存在或未上架");
                    }
                    return position.code();
                }
            }
        }
        throw new BizException(ErrorCode.E1101,
                "岗位不存在（positionId=" + positionId + "）");
    }
}
