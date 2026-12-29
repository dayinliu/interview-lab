package com.interviewlab.bank.dto;

/**
 * B1 岗位项（05 §5.4.2：{id,code,name,icon,description,questionCount,questionTarget,status}）。
 */
public record PositionVO(Long id, String code, String name, String icon, String description,
                         long questionCount, int questionTarget, Integer status) {
}
