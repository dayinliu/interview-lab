package com.interviewlab.user.dto;

/**
 * A2 账密登录请求（05 §5.4.1：{@code {username,password}}）。
 * 不做格式校验（A2 特有码仅 U2101/U2102/U5101，防枚举统一「用户名或密码错误」）。
 */
public record LoginReq(String username, String password) {
}
