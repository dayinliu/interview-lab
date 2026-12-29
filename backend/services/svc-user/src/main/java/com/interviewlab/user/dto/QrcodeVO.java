package com.interviewlab.user.dto;

/**
 * A9 微信扫码二维码响应（05 §5.4.1：{@code {ticket,qrcodeContent,expireInSeconds}}）。
 */
public record QrcodeVO(String ticket, String qrcodeContent, long expireInSeconds) {
}
