package com.interviewlab.learning.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * L8 错题项（05 §5.4.4：{@code WrongVO{questionId,title,difficulty,wrongCount,wrongAt,resolved}}）。
 */
public record WrongVO(Long questionId, String title, Integer difficulty, Integer wrongCount,
                      @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime wrongAt,
                      Integer resolved) {
}
