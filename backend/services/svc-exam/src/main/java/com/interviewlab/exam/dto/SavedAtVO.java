package com.interviewlab.exam.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * E4 暂存返回（{@code {savedAt}}）。
 */
public record SavedAtVO(@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime savedAt) {
}
