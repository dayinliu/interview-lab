package com.interviewlab.learning.integration;

import com.interviewlab.api.contract.dto.RouteSnapDTO;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 路线目录（R1/R2/L17 渲染路线结构与名称的数据源）。
 *
 * <p><b>契约缺口已关闭（2026-12-29 Lead 增补）</b>：BankInternalClient 现有
 * {@code GET /internal/bank/routes/batch?ids=}（上架路线 + 真实阶段 + 阶段题目序）。
 * 本组件按读写两类语义收口：</p>
 * <ul>
 *   <li>{@link #requireStructure(long)}：写路径 R2 fail-fast——bank 降级抛 503 G5301，
 *       路线不存在/下架返回 null（调用方映射 404 B3103）；</li>
 *   <li>{@link #structures(Collection)}：读路径 R1/L17 lenient——bank 降级返回空映射，
 *       调用方以本地已知行降级渲染（04 §4「降级用缓存」语义）。</li>
 * </ul>
 */
@Component
public class RouteDirectory {

    private final BankQuestionGateway bankQuestionGateway;

    public RouteDirectory(BankQuestionGateway bankQuestionGateway) {
        this.bankQuestionGateway = bankQuestionGateway;
    }

    /**
     * 写路径取路线结构（fail-fast）。bank 降级 → 503 G5301；路线不存在/下架 → null。
     */
    public RouteSnapDTO requireStructure(long routeId) {
        Map<Long, RouteSnapDTO> routes = bankQuestionGateway.requireRoutes(Collections.singletonList(routeId));
        return routes.get(routeId);
    }

    /**
     * 读路径批量取路线结构（lenient）。bank 降级 → 空映射；缺失 id 不在映射中。
     */
    public Map<Long, RouteSnapDTO> structures(Collection<Long> routeIds) {
        return bankQuestionGateway.fetchRoutesLenient(routeIds);
    }

    /** 路线全量题数（结构分母，未开始的题计入）；结构为 null 返回 0。 */
    public static long structureTotal(RouteSnapDTO route) {
        if (route == null || route.stages() == null) {
            return 0L;
        }
        long total = 0;
        for (RouteSnapDTO.Stage stage : route.stages()) {
            if (stage.questionIds() != null) {
                total += stage.questionIds().size();
            }
        }
        return total;
    }

    /** 题目所属阶段 id（首个命中；不在路线内返回 null）。 */
    public static Long stageOf(RouteSnapDTO route, long questionId) {
        if (route == null || route.stages() == null) {
            return null;
        }
        for (RouteSnapDTO.Stage stage : route.stages()) {
            if (stage.questionIds() != null && stage.questionIds().contains(questionId)) {
                return stage.id();
            }
        }
        return null;
    }
}
