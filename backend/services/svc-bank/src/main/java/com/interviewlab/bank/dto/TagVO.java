package com.interviewlab.bank.dto;

/**
 * B26 标签视图（{id,name,type,hotCount,status}）。
 */
public record TagVO(Long id, String name, String type, Integer hotCount, Integer status) {
}
