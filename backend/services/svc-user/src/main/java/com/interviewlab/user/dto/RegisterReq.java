package com.interviewlab.user.dto;

import jakarta.validation.constraints.Size;

/**
 * A1 注册请求（05 §5.4.1：{@code {username,password,nickname?}}）。
 *
 * <p>username/password 的格式与强度校验在服务层 {@code AccountPolicy} 完成
 * （契约特有码 U1101/U1102，不走 Bean Validation 的 G0101）；nickname 仅限长度。</p>
 */
public record RegisterReq(String username, String password,
                          @Size(max = 50, message = "昵称最长 50 字") String nickname) {
}
