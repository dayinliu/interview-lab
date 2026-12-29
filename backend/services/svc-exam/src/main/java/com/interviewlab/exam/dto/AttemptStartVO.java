package com.interviewlab.exam.dto;

import java.util.List;

/**
 * E2 开考返回（{@code {attemptId,durationMin,questions:[{questionId,sortOrder,title,difficulty}]}}）。
 * 题面即开即得（快照渲染）；参考答案在交卷报告后可查（05 契约）。
 */
public record AttemptStartVO(Long attemptId, Integer durationMin, List<StartQuestion> questions) {

    /** 开考题面项。 */
    public record StartQuestion(Long questionId, Integer sortOrder, String title, Integer difficulty) {
    }
}
