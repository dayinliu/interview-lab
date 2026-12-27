package com.interviewlab.api.contract.dto;

/**
 * B31/B32 题目快照（写入时点快照冗余字段，02 §8）：
 * 题目被下架/删除后历史记录仍可渲染「已下架」态，不产生跨库回查。
 */
public record QuestionSnapDTO(Long id, String title, Integer difficulty, String positionCode,
                              Long categoryId, String categoryName, Integer status) {
}
