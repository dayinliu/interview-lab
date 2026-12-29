package com.interviewlab.user.dto;

/**
 * A10 扫码状态轮询响应（05 §5.4.1：{@code {state,token?,user?}}）。
 * state：WAITING/SCANNED/CONFIRMED/EXPIRED；仅 CONFIRMED 携带 token 与 user，
 * 且票据取走即删（一次性）。
 */
public record WechatStatusVO(String state, String token, UserBriefVO user) {

    public static final String STATE_WAITING = "WAITING";
    public static final String STATE_SCANNED = "SCANNED";
    public static final String STATE_CONFIRMED = "CONFIRMED";
    public static final String STATE_EXPIRED = "EXPIRED";
}
