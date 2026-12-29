package com.interviewlab.bank.dto;

/**
 * B8/B9 学习路线视图（{id,slug,name,description,level,estDays,stageCount,questionCount}）。
 */
public record RouteVO(Long id, String slug, String name, String description, Integer level,
                      Integer estDays, long stageCount, long questionCount) {
}
