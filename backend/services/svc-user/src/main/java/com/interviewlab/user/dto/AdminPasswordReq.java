package com.interviewlab.user.dto;

/**
 * A15 管理端重置密码请求（05 §5.4.1：{@code {password}}，强度 U1102 服务层校验）。
 */
public record AdminPasswordReq(String password) {
}
