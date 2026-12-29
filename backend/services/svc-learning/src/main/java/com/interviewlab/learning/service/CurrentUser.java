package com.interviewlab.learning.service;

import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;

/**
 * 当前用户守卫（05 §2 矩阵：learning 全部用户面接口=登录档，网关强制 + 服务端二次校验）。
 * 直连绕过网关无透传头 → 401 G0201（与 bank B6 同款防御）。
 */
public final class CurrentUser {

    private CurrentUser() {
    }

    /** 必须已登录，返回用户 id。 */
    public static long requireUserId() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new BizException(ErrorCode.G0201);
        }
        return userId;
    }
}
