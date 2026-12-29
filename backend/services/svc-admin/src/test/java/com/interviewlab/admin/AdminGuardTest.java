package com.interviewlab.admin;

import com.interviewlab.admin.admin.AdminGuard;
import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 管理端守卫 L1（05 §2：/api/admin/** 服务端二次校验双保险）：
 * 匿名/USER → O2101；ADMIN 放行；上下文必须清理（线程池复用泄漏防线）。
 */
class AdminGuardTest {

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void anonymous_and_user_role_should_be_rejected_with_o2101() {
        assertThatThrownBy(AdminGuard::requireAdmin)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.O2101));
        UserContext.set(new UserPrincipal(1L, "user", "USER"));
        assertThatThrownBy(AdminGuard::requireAdmin)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.O2101));
    }

    @Test
    void admin_principal_should_pass_through() {
        UserContext.set(new UserPrincipal(9L, "admin", "ADMIN"));
        assertThatCode(AdminGuard::requireAdmin).doesNotThrowAnyException();
        assertThat(AdminGuard.requireAdmin().userId()).isEqualTo(9L);
    }
}
