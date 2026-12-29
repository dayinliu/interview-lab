package com.interviewlab.user.dto;

import jakarta.validation.constraints.Size;

/**
 * A6 资料更新请求（05 §5.4.1：{@code {nickname?,avatar?}}，均可选）。
 */
public record UpdateMeReq(@Size(max = 50, message = "昵称最长 50 字") String nickname,
                          @Size(max = 255, message = "头像地址最长 255 字") String avatar) {
}
