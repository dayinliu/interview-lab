package com.interviewlab.bank.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** bank 侧 trace-lab 场景白名单：仅接受 normal/error/timeout。 */
class BankProbeScenariosTest {

    @Test
    void parses_three_whitelisted_scenarios() {
        assertThat(BankProbeScenarios.parse("normal")).isEqualTo(BankProbeScenarios.NORMAL);
        assertThat(BankProbeScenarios.parse("error")).isEqualTo(BankProbeScenarios.ERROR);
        assertThat(BankProbeScenarios.parse("timeout")).isEqualTo(BankProbeScenarios.TIMEOUT);
    }

    @Test
    void rejects_null_blank_and_arbitrary_values_with_g0101() {
        assertThatThrownBy(() -> BankProbeScenarios.parse(null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> BankProbeScenarios.parse("")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> BankProbeScenarios.parse("NORMAL")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> BankProbeScenarios.parse("async")).as("async 仅 exam 侧").isInstanceOf(BizException.class);
        assertThatThrownBy(() -> BankProbeScenarios.parse("SELECT 1; DROP TABLE x")).isInstanceOf(BizException.class);
    }

    @Test
    void scenario_values_are_stable_contract() {
        assertThat(BankProbeScenarios.NORMAL.value()).isEqualTo("normal");
        assertThat(BankProbeScenarios.ERROR.value()).isEqualTo("error");
        assertThat(BankProbeScenarios.TIMEOUT.value()).isEqualTo("timeout");
    }
}
