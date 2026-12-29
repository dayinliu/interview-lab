package com.interviewlab.ai.dto;

/** I9 done 载荷：{sessionId, interviewId, rounds, firstQuestion}。 */
public record InterviewStartDoneVO(Long sessionId, Long interviewId, int rounds,
                                   String firstQuestion) {
}
