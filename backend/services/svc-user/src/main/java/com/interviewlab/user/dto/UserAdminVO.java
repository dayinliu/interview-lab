package com.interviewlab.user.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * A12 管理端用户列表项（05 §5.4.1：{@code {id,username,nickname,role,status,createdAt,lastLoginAt}}）。
 */
public record UserAdminVO(Long id, String username, String nickname, String role, Integer status,
                          @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt,
                          @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime lastLoginAt) {
}
