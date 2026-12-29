package com.interviewlab.ai.controller;

import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;

/**
 * 登录档守卫（05 §2 访问控制矩阵：全部 ai 用户面接口登录可用）。
 * 网关 JwtAuth 为第一道（登录必需）；服务端缺透传身份 → 401 G0201
 * （直连绕网关双保险，与 svc-user/svc-bank 语义一致）。
 */
public final class CurrentUser {

    private CurrentUser() {
    }

    /** 当前登录用户；缺失（未经网关）→ 401 G0201。 */
    public static UserPrincipal requireUser() {
        UserPrincipal principal = UserContext.get();
        if (principal == null || principal.userId() == null) {
            throw new BizException(ErrorCode.G0201);
        }
        return principal;
    }
}
