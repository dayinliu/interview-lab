package com.interviewlab.api.contract;

import com.interviewlab.api.contract.client.AiInternalClient;
import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.client.ExamInternalClient;
import com.interviewlab.api.contract.client.LearningInternalClient;
import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.client.UserInternalClient;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.api.contract.fallback.AiInternalClientFallbackFactory;
import com.interviewlab.api.contract.fallback.BankInternalClientFallbackFactory;
import com.interviewlab.api.contract.fallback.ExamInternalClientFallbackFactory;
import com.interviewlab.api.contract.fallback.LearningInternalClientFallbackFactory;
import com.interviewlab.api.contract.fallback.OpsAuditInternalClientFallbackFactory;
import com.interviewlab.api.contract.fallback.UserInternalClientFallbackFactory;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

/**
 * 降级实现（02 §6）：全部 Client 的 fallback 必须返回 G5301 降级标记（503 envelope），
 * 且绝不抛出异常（降级路径必须可安全调用）。
 */
class InternalClientFallbackTest {

    private static final Throwable CAUSE = new RuntimeException("connect timeout");

    @Test
    void user_fallback_should_degrade_all_methods_with_g5301() {
        UserInternalClient fallback = new UserInternalClientFallbackFactory().create(CAUSE);
        assertThat(fallback.batchUsers("1,2").getCode()).isEqualTo("G5301");
        assertThat(fallback.statsSummary().getCode()).isEqualTo("G5301");
        assertThat(fallback.statsTrend(30).getCode()).isEqualTo("G5301");
    }

    @Test
    void bank_fallback_should_degrade_all_methods_with_g5301() {
        BankInternalClient fallback = new BankInternalClientFallbackFactory().create(CAUSE);
        assertThat(fallback.questionsBatch("1,2").getCode()).isEqualTo("G5301");
        com.interviewlab.api.contract.dto.QuestionSampleResult sample = fallback.questionsSample("java", 5L, 2, 10);
        assertThat(sample.getCode()).isEqualTo("G5301");
        assertThat(sample.isShort()).isFalse();   // 降级响应同样显式输出 short 布尔（非不足语义）
        assertThat(fallback.statsSummary().getCode()).isEqualTo("G5301");
        assertThat(fallback.statsTrend(30).getCode()).isEqualTo("G5301");
    }

    @Test
    void question_sample_result_should_serialize_envelope_shape_with_short_flag() {
        // B32 专用响应（05 契约「不足时返回全部并附 short=true」）：envelope 形制 + 顶层 short
        com.interviewlab.api.contract.dto.QuestionSampleResult ok =
                com.interviewlab.api.contract.dto.QuestionSampleResult.ok(
                        List.of(new com.interviewlab.api.contract.dto.QuestionSnapDTO(
                                1L, "题", 2, "java", 11L, "集合框架", 1)), true);
        assertThat(ok.isSuccess()).isTrue();
        assertThat(ok.isShort()).isTrue();
        assertThat(ok.getData()).hasSize(1);
        assertThat(ok.getCode()).isEqualTo(0);
        assertThat(ok.getTimestamp()).isNotBlank();
        // 空结果：short 恒输出（不足语义显式化）
        com.interviewlab.api.contract.dto.QuestionSampleResult empty =
                com.interviewlab.api.contract.dto.QuestionSampleResult.ok(List.of(), true);
        assertThat(empty.isShort()).isTrue();
        assertThat(empty.getData()).isEmpty();
    }

    @Test
    void learning_fallback_should_degrade_all_methods_with_g5301() {
        LearningInternalClient fallback = new LearningInternalClientFallbackFactory().create(CAUSE);
        assertThat(fallback.summary(1001L).getCode()).isEqualTo("G5301");
        assertThat(fallback.statsSummary().getCode()).isEqualTo("G5301");
        assertThat(fallback.statsTrend(30).getCode()).isEqualTo("G5301");
    }

    @Test
    void exam_fallback_should_degrade_all_methods_with_g5301() {
        ExamInternalClient fallback = new ExamInternalClientFallbackFactory().create(CAUSE);
        assertThat(fallback.statsSummary().getCode()).isEqualTo("G5301");
        assertThat(fallback.statsTrend(30).getCode()).isEqualTo("G5301");
    }

    @Test
    void ai_fallback_should_degrade_all_methods_with_g5301() {
        AiInternalClient fallback = new AiInternalClientFallbackFactory().create(CAUSE);
        assertThat(fallback.statsSummary().getCode()).isEqualTo("G5301");
        assertThat(fallback.statsTrend(30).getCode()).isEqualTo("G5301");
    }

    @Test
    void ops_audit_fallback_should_swallow_and_degrade_without_exception() {
        OpsAuditInternalClient fallback = new OpsAuditInternalClientFallbackFactory().create(CAUSE);
        assertThatNoException().isThrownBy(() -> {
            Result<Void> result = fallback.audit(new AuditLogDTO("svc-bank", "B14", "question", "123", "创建题目", null));
            assertThat(result.getCode()).isEqualTo("G5301");
            assertThat(result.isSuccess()).isFalse();
            assertThat(result.getData()).isNull();
        });
    }

    /** rev-qual R1：降级 entry 为 null（上游未判空直接上报）也不得抛异常。 */
    @Test
    void ops_audit_fallback_should_swallow_null_entry() {
        OpsAuditInternalClient fallback = new OpsAuditInternalClientFallbackFactory().create(CAUSE);
        assertThatNoException().isThrownBy(() -> {
            Result<Void> result = fallback.audit(null);
            assertThat(result.getCode()).isEqualTo("G5301");
            assertThat(result.isSuccess()).isFalse();
            assertThat(result.getData()).isNull();
        });
    }

    /** rev-qual R1：每个 fallback 结果真实校验——非成功、data 恒 null。 */
    @Test
    void all_fallback_results_should_be_failure_with_null_data() {
        UserInternalClient user = new UserInternalClientFallbackFactory().create(CAUSE);
        BankInternalClient bank = new BankInternalClientFallbackFactory().create(CAUSE);
        LearningInternalClient learning = new LearningInternalClientFallbackFactory().create(CAUSE);
        ExamInternalClient exam = new ExamInternalClientFallbackFactory().create(CAUSE);
        AiInternalClient ai = new AiInternalClientFallbackFactory().create(CAUSE);

        org.assertj.core.api.Assertions.assertThatCode(() -> {
            assertThat(user.batchUsers("1")).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(user.statsSummary()).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(user.statsTrend(30)).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(bank.questionsBatch("1")).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(bank.questionsSample("java", 5L, 2, 10)).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(bank.statsSummary()).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(bank.statsTrend(30)).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(learning.summary(1001L)).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(learning.statsSummary()).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(learning.statsTrend(30)).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(exam.statsSummary()).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(exam.statsTrend(30)).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(ai.statsSummary()).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
            assertThat(ai.statsTrend(30)).satisfies(r -> {
                assertThat(r.isSuccess()).isFalse();
                assertThat(r.getData()).isNull();
            });
        }).doesNotThrowAnyException();

        assertThat(ErrorCode.G5301.getHttpStatus()).isEqualTo(503);
    }

    /** rev-qual R1：create(null)（无 cause 场景）也必须安全产出 G5301 降级标记。 */
    @Test
    void all_fallback_factories_should_tolerate_null_cause() {
        assertThatNoException().isThrownBy(() -> {
            assertThat(new UserInternalClientFallbackFactory().create(null).statsSummary().isSuccess()).isFalse();
            assertThat(new BankInternalClientFallbackFactory().create(null).statsSummary().isSuccess()).isFalse();
            assertThat(new LearningInternalClientFallbackFactory().create(null).statsSummary().isSuccess()).isFalse();
            assertThat(new ExamInternalClientFallbackFactory().create(null).statsSummary().isSuccess()).isFalse();
            assertThat(new AiInternalClientFallbackFactory().create(null).statsSummary().isSuccess()).isFalse();
            assertThat(new OpsAuditInternalClientFallbackFactory().create(null)
                    .audit(new AuditLogDTO("svc-x", "O1", "obj", "1", "d", "127.0.0.1")).isSuccess()).isFalse();
        });
    }
}
