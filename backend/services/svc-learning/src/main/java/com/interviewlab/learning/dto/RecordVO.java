package com.interviewlab.learning.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * L5 学习记录项（05 §5.4.4：{@code RecordVO{questionId,title,difficulty,positionCode,status,readCount,lastReadAt}}）。
 */
public record RecordVO(Long questionId, String title, Integer difficulty, String positionCode,
                       Integer status, Integer readCount,
                       @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime lastReadAt) {
}
