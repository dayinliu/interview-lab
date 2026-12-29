package com.interviewlab.exam.integration;

import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.dto.QuestionSampleResult;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * svc-exam → svc-bank 组卷选题网关（02 §6 / 04 §4）。
 *
 * <p>封装 B32 {@code GET /internal/bank/questions/sample}（适配 M2 B32 short 专用响应）：
 * envelope 解包 + 降级语义。组卷为管理写路径，bank 降级 fail-fast → 503 G5301
 * （快照缺失保护，04 §4 同款原则）。</p>
 *
 * <p>「不足时返回全部并附 short=true」的缺口判定由 {@code PaperAssembler} 基于
 * {@link QuestionSampleResult#isShort()} 与条目数量比对完成（本网关透传原始响应语义）。</p>
 */
@Component
public class BankPaperGateway {

    private static final Logger log = LoggerFactory.getLogger(BankPaperGateway.class);

    private final BankInternalClient bankInternalClient;

    public BankPaperGateway(BankInternalClient bankInternalClient) {
        this.bankInternalClient = bankInternalClient;
    }

    /**
     * B32 随机抽样（组卷单条目）：返回命中快照与 short 标志。
     * bank 降级/失败 → 503 G5301（fail-fast，不落半截卷）。
     */
    public SampleResult sample(String position, Long categoryId, Integer difficulty, int count) {
        QuestionSampleResult resp;
        try {
            resp = bankInternalClient.questionsSample(position, categoryId, difficulty, count);
        } catch (Exception e) {
            log.warn("[exam] B32 调用异常（fail-fast）: {}", e.getMessage());
            throw new BizException(ErrorCode.G5301);
        }
        if (resp == null || !resp.isSuccess()) {
            log.warn("[exam] B32 降级/失败（fail-fast）: code={}", resp != null ? resp.getCode() : "null");
            throw new BizException(ErrorCode.G5301);
        }
        List<QuestionSnapDTO> items = resp.getData() == null ? List.of() : resp.getData();
        return new SampleResult(items, resp.isShort());
    }

    /** 抽样结果（快照 + short 不足标志，M2 B32 适配）。 */
    public record SampleResult(List<QuestionSnapDTO> items, boolean shortResult) {
    }
}
