package com.interviewlab.user.service;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 账号策略边界（03 §3.4 U1101/U1102 判定口径，06 §2 必测：注册校验边界）。
 */
class AccountPolicyTest {

    private final AccountPolicy policy = new AccountPolicy();

    // ---- U1101：用户名 ----

    @Test
    void should_reject_username_when_too_short() {
        // 3 位（下界 4-1）
        assertThatThrownBy(() -> policy.checkUsername("abc"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1101));
    }

    @Test
    void should_accept_username_at_min_and_max_boundary() {
        assertThatCode(() -> policy.checkUsername("abcd")).doesNotThrowAnyException();           // 4 位
        assertThatCode(() -> policy.checkUsername("u".repeat(50))).doesNotThrowAnyException();   // 50 位
    }

    @Test
    void should_reject_username_when_too_long_or_blank() {
        assertThatThrownBy(() -> policy.checkUsername("u".repeat(51))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> policy.checkUsername(null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> policy.checkUsername("    ")).isInstanceOf(BizException.class);
    }

    @Test
    void should_reject_username_with_whitespace() {
        assertThatThrownBy(() -> policy.checkUsername("ab cd")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> policy.checkUsername("ab\tcd")).isInstanceOf(BizException.class);
    }

    // ---- U1101/U1102：密码 ----

    @Test
    void should_reject_password_when_format_invalid() {
        assertThatThrownBy(() -> policy.checkPasswordFormat("12345"))  // 5 位（下界 6-1）
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1101));
        assertThatThrownBy(() -> policy.checkPasswordFormat("p".repeat(51)))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> policy.checkPasswordFormat("a b1c1d1"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void should_reject_password_when_strength_insufficient() {
        // 7 位数字（≥6 格式合法但 <8 强度不足）
        assertThatThrownBy(() -> policy.checkPasswordStrength("1234567"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        // 8 位纯字母（无数字）
        assertThatThrownBy(() -> policy.checkPasswordStrength("abcdefgh"))
                .isInstanceOf(BizException.class);
        // 8 位纯数字（无字母）
        assertThatThrownBy(() -> policy.checkPasswordStrength("12345678"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void should_accept_strong_password() {
        assertThatCode(() -> policy.checkPassword("passw0rd")).doesNotThrowAnyException();  // 8 位字母+数字
        assertThatCode(() -> policy.checkPassword("P".repeat(30) + "1")).doesNotThrowAnyException();
    }

    // ---- A7/A15 仅密码路径：格式与强度不符统一 U1102（qual R1：U1101 仅注册场景专用） ----

    @Test
    void should_password_only_path_throw_u1102_for_both_format_and_strength() {
        // 格式不符（过短/过长/含空白）→ U1102（此前口径 U1101，qual R1 统一改 U1102）
        assertThatThrownBy(() -> policy.checkPassword("a b1"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        assertThatThrownBy(() -> policy.checkPassword("ab1"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        assertThatThrownBy(() -> policy.checkPassword("p".repeat(51)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        // 强度不足 → U1102（口径不变）
        assertThatThrownBy(() -> policy.checkPassword("1234567"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        // null 同走 U1102
        assertThatThrownBy(() -> policy.checkPassword(null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
    }

    @Test
    void should_register_check_run_policy_in_order() {
        // 用户名过短：先报 U1101（不因弱密码掩盖用户名问题）
        assertThatThrownBy(() -> policy.checkForRegister("ab", "1234567"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1101));
        // 用户名合法 + 弱密码 → U1102
        assertThatThrownBy(() -> policy.checkForRegister("alice", "1234567"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        // 全部合法 → 通过
        assertThatCode(() -> policy.checkForRegister("alice", "passw0rd")).doesNotThrowAnyException();
    }
}
