package com.interviewlab.bank.dto;

import java.util.List;

/**
 * B9 路线详情：{route:RouteVO, stages:[RouteStageVO]}。
 */
public record RouteDetailVO(RouteVO route, List<RouteStageVO> stages) {
}
