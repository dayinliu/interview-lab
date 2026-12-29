package com.interviewlab.bank.dto;

/**
 * B2 分类项（05 §5.4.2：{id,slug,name,icon,description,questionCount,questionTarget}）。
 */
public record CategoryVO(Long id, String slug, String name, String icon, String description,
                         long questionCount, int questionTarget) {
}
