package com.interviewlab.user.dto;

/**
 * GET /me/avatar 响应 data（v2 头像接口增量）：
 * {@code {imageBase64:string}}，仅 JPEG 裸内容 Base64（不带 data URL 前缀）；
 * 无头像时 envelope data 为 {@code null}（控制器返回 {@code Result.ok(null)}）。
 */
public record AvatarImageVO(String imageBase64) {
}
