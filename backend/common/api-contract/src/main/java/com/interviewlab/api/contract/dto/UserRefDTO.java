package com.interviewlab.api.contract.dto;

/** A16 用户引用（不可变快照）。 */
public record UserRefDTO(Long id, String username, String nickname, String role, Integer status) {
}
