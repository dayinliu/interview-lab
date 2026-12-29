package com.interviewlab.user.dto;

/**
 * A3 刷新响应（05 §5.4.1：{@code {accessToken,expiresIn}}；refresh 一次性，用后作废不轮换）。
 */
public record RefreshVO(String accessToken, long expiresIn) {
}
