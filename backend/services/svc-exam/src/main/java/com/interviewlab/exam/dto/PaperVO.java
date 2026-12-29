package com.interviewlab.exam.dto;

/**
 * E1 试卷列表项（05 §5.4.5：{@code PaperVO{id,name,mode,totalCount,durationMin,positionCode}}）。
 */
public record PaperVO(Long id, String name, String mode, Integer totalCount, Integer durationMin,
                      String positionCode) {
}
