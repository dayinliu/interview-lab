package com.interviewlab.bank.dto;

import java.util.List;

/**
 * B11 题单详情：{collection:CollectionVO, items:[QuestionBriefVO]}。
 */
public record CollectionDetailVO(CollectionVO collection, List<QuestionBriefVO> items) {
}
