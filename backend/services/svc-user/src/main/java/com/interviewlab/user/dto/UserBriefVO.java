package com.interviewlab.user.dto;

/**
 * 用户简要信息（05 §5.4.1 A2 user 字段：{@code {id,username,nickname,role,avatar}}）。
 * A10 微信扫码 CONFIRMED 的 user 复用本结构。
 */
public record UserBriefVO(Long id, String username, String nickname, String role, String avatar) {
}
