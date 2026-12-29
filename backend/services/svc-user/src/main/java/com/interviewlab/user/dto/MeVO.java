package com.interviewlab.user.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * A5/A6 当前用户响应（05 §5.4.1：{@code {id,username,nickname,role,avatar,createdAt,lastLoginAt}}）。
 * 时间输出 {@code yyyy-MM-dd HH:mm:ss}（03 §4 JSON 时间格式约定）。
 */
public record MeVO(Long id, String username, String nickname, String role, String avatar,
                   @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt,
                   @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime lastLoginAt) {
}
