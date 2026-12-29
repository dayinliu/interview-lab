package com.interviewlab.ai.dto;

/** I10 done 载荷：{round, finished, nextQuestion?}（round=刚完成的轮次）。 */
public record InterviewReplyDoneVO(int round, boolean finished, String nextQuestion) {
}
