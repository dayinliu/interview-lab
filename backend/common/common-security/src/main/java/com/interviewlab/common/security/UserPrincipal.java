package com.interviewlab.common.security;

/**
 * 当前用户身份（不可变）：由 gateway 解析 Access Token 后以透传头注入，
 * 业务服务零鉴权逻辑，只信任内网透传头（02 §4）。
 */
public record UserPrincipal(Long userId, String username, String role) {

    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_USER = "USER";

    public boolean isAdmin() {
        return ROLE_ADMIN.equals(role);
    }
}
