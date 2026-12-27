package com.interviewlab.exam.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** trace-lab 场景白名单：仅接受固定枚举，拒绝任意参数（08 §4 红线）。 */
class TraceLabScenariosTest {

    @Test
    void parses_all_four_whitelisted_scenarios() {
        assertThat(TraceLabScenarios.parse("normal")).isEqualTo(TraceLabScenarios.NORMAL);
        assertThat(TraceLabScenarios.parse("error")).isEqualTo(TraceLabScenarios.ERROR);
        assertThat(TraceLabScenarios.parse("timeout")).isEqualTo(TraceLabScenarios.TIMEOUT);
        assertThat(TraceLabScenarios.parse("async")).isEqualTo(TraceLabScenarios.ASYNC);
    }

    @Test
    void rejects_null_blank_and_arbitrary_values_with_g0101() {
        assertThatThrownBy(() -> TraceLabScenarios.parse(null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.G0101);
        assertThatThrownBy(() -> TraceLabScenarios.parse("")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> TraceLabScenarios.parse("  ")).isInstanceOf(BizException.class);
        // 任意延迟/目标/SQL 一类注入尝试全部拒绝
        assertThatThrownBy(() -> TraceLabScenarios.parse("delay=10s")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> TraceLabScenarios.parse("DROP TABLE t")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> TraceLabScenarios.parse("NORMAL")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> TraceLabScenarios.parse("error;timeout")).isInstanceOf(BizException.class);
    }

    @Test
    void scenario_values_are_stable_contract() {
        assertThat(TraceLabScenarios.NORMAL.value()).isEqualTo("normal");
        assertThat(TraceLabScenarios.ERROR.value()).isEqualTo("error");
        assertThat(TraceLabScenarios.TIMEOUT.value()).isEqualTo("timeout");
        assertThat(TraceLabScenarios.ASYNC.value()).isEqualTo("async");
    }
}
