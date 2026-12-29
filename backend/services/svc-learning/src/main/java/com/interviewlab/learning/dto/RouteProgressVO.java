package com.interviewlab.learning.dto;

import java.util.List;

/**
 * R1 路线进度（{@code {routeId,doneCount,total,stages:[{stageId,doneCount,total}]}}）。
 *
 * <p><b>契约缺口说明</b>：bank internal 无路线结构接口（见 integration.RouteDirectory），
 * total/stages 基于本地 route_progress 已知行聚合（真实本地态）；路线全量题数
 * 待契约增补后接入。</p>
 */
public record RouteProgressVO(Long routeId, long doneCount, long total, List<StageProgress> stages) {

    /** 阶段进度项。 */
    public record StageProgress(Long stageId, long doneCount, long total) {
    }
}
