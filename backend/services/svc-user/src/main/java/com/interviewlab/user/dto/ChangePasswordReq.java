package com.interviewlab.user.dto;

/**
 * A7 修改密码请求（05 §5.4.1：{@code {oldPassword,newPassword}}）。
 * 强度校验（U1102）与旧密码验证（U2101）在服务层完成。
 */
public record ChangePasswordReq(String oldPassword, String newPassword) {
}
