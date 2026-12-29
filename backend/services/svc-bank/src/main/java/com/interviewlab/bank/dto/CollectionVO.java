package com.interviewlab.bank.dto;

/**
 * B10 题单视图（{id,slug,name,description,questionCount}）。
 */
public record CollectionVO(Long id, String slug, String name, String description, long questionCount) {
}
