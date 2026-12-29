package com.interviewlab.user.dto;

/**
 * A2 登录响应（05 §5.4.1：{@code {accessToken,refreshToken,expiresIn,user}}）。
 * expiresIn 为 access Token 剩余有效期秒数。
 */
public record LoginVO(String accessToken, String refreshToken, long expiresIn, UserBriefVO user) {
}
