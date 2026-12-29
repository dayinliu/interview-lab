package com.interviewlab.ai.dto;

/** I11 响应：{interviewId, status:SCORING|DONE}（评分异步生成，前端轮询 I12）。 */
public record InterviewFinishVO(Long interviewId, String status) {
}
