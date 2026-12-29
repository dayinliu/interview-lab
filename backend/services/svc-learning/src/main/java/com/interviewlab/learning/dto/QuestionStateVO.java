package com.interviewlab.learning.dto;

/**
 * L20 题目个人学习态（{@code {status,readCount,favorited,inWrongBook,hasNote}}）。
 * 前端与 B5 并行请求（02 §8 无环原则：bank 零依赖 learning）。
 * status 为 0 未学（无记录/未标记）；inWrongBook 仅统计未解决错题。
 */
public record QuestionStateVO(Integer status, Integer readCount, boolean favorited,
                              boolean inWrongBook, boolean hasNote) {
}
