package com.interviewlab.bank.dto;

import java.util.List;

/**
 * B9 路线阶段（{id,name,goal,items:[QuestionBriefVO]}）。
 */
public record RouteStageVO(Long id, String name, String goal, List<QuestionBriefVO> items) {
}
