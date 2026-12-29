package com.interviewlab.admin.admin;

import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;

/**
 * 管理端访问守卫（05 §2：/api/admin/** 网关 JwtAuth+RoleCheck(ADMIN) 强制 +
 * 服务端二次校验双保险；直连绕过网关无透传身份/非 ADMIN → 403 O2101，
 * 与 svc-user/svc-bank/svc-ai 同款）。
 */
public final class AdminGuard {

    private AdminGuard() {
    }

    public static UserPrincipal requireAdmin() {
        UserPrincipal principal = UserContext.get();
        if (principal == null || !principal.isAdmin()) {
            throw new BizException(ErrorCode.O2101);
        }
        return principal;
    }
}
