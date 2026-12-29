package com.interviewlab.ai.dto;

import java.util.List;

/** I12 评分对象：{dimensions:[…], overall}（四维，overall=加权综合）。 */
public record InterviewScoresVO(List<ScoreDimensionVO> dimensions, Integer overall) {
}
