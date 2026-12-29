package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.interviewlab.api.contract.dto.RouteSnapDTO;
import com.interviewlab.learning.dto.RouteProgressVO;
import com.interviewlab.learning.entity.RouteProgress;
import com.interviewlab.learning.integration.RouteDirectory;
import com.interviewlab.learning.mapper.RouteProgressMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 学习路线进度（05 §5.4.3 R1/R2）。内容面在 svc-bank（B8/B9），本服务只承载进度。
 *
 * <p><b>真实路线结构（契约增补 routesBatch 后，2026-12-29）</b>：</p>
 * <ul>
 *   <li>R1：bank 结构校验路线存在（缺失/下架 → 404 B3103）；total 为<b>结构全量分母</b>
 *       （未开始的题计入）；stages 按结构真实 stageId 聚合，done 行按 questionId
 *       归属到阶段（兼容历史 stage_id=0 占位行）；doneCount 同按<b>当前结构成员</b>
 *       过滤（与 ΣstageDone 恒一致，内容编辑后历史 done 行不虚增）；bank 降级 →
 *       本地已知行降级渲染（lenient，04 §4「降级用缓存」）；</li>
 *   <li>R2：结构校验路线存在与<b>题目归属</b>（不在任何阶段 → 404 B3103「题目不属于
 *       该路线」），落真实 stageId；uk_user_question 跨路线冲突 → B3103；
 *       bank 降级 → 写路径 fail-fast 503 G5301（不放行无校验的进度写入）。</li>
 * </ul>
 */
@Service
public class RouteProgressService {

    /** 历史占位 stage_id（契约缺口期遗留；新写入均为真实 stage，读侧按题目归属兼容）。 */
    public static final long STAGE_UNKNOWN = 0L;

    private final RouteProgressMapper routeProgressMapper;
    private final RouteDirectory routeDirectory;

    public RouteProgressService(RouteProgressMapper routeProgressMapper, RouteDirectory routeDirectory) {
        this.routeProgressMapper = routeProgressMapper;
        this.routeDirectory = routeDirectory;
    }

    /** R1 路线进度（结构全量分母 + 结构阶段聚合；bank 降级回落本地已知行 lenient）。 */
    public RouteProgressVO progress(long userId, long routeId) {
        RouteSnapDTO route;
        List<RouteProgress> rows;
        try {
            route = routeDirectory.requireStructure(routeId);
        } catch (BizException e) {
            // 读路径 lenient：bank 降级 → 本地已知行降级渲染（04 §4「降级用缓存」，置灰语义）
            rows = rowsOf(userId, routeId);
            long doneCount = rows.stream().filter(r -> r.getDone() != null && r.getDone() == 1).count();
            return new RouteProgressVO(routeId, doneCount, rows.size(), List.of(
                    new RouteProgressVO.StageProgress(STAGE_UNKNOWN, doneCount, rows.size())));
        }
        if (route == null) {
            // 路线不存在/已下架（05 §1 防枚举一致语义，契约特有码 B3103）
            throw new BizException(ErrorCode.B3103);
        }
        rows = rowsOf(userId, routeId);
        // 结构阶段聚合：total=阶段全量（未开始计入），done 按 questionId 归属（兼容占位行）
        List<RouteProgressVO.StageProgress> stages = new ArrayList<>();
        Set<Long> memberIds = new HashSet<>();
        if (route.stages() != null) {
            for (RouteSnapDTO.Stage stage : route.stages()) {
                long stageTotal = stage.questionIds() == null ? 0 : stage.questionIds().size();
                if (stage.questionIds() != null) {
                    memberIds.addAll(stage.questionIds());
                }
                long stageDone = 0;
                if (stageTotal > 0) {
                    for (RouteProgress row : rows) {
                        if (row.getDone() != null && row.getDone() == 1
                                && row.getQuestionId() != null && stage.questionIds().contains(row.getQuestionId())) {
                            stageDone++;
                        }
                    }
                }
                stages.add(new RouteProgressVO.StageProgress(stage.id(), stageDone, stageTotal));
            }
        }
        // doneCount 口径（rev-qual F9 修复）：只统计当前结构成员内的 done 行，
        // 与 ΣstageDone 恒一致——题目被移出路线结构后，历史 done 行不再计入总量
        // （doneCount ≤ total 恒成立，避免内容编辑后出现 done>total 的口径分叉）
        long doneCount = rows.stream()
                .filter(r -> r.getDone() != null && r.getDone() == 1
                        && r.getQuestionId() != null && memberIds.contains(r.getQuestionId()))
                .count();
        return new RouteProgressVO(routeId, doneCount, RouteDirectory.structureTotal(route), stages);
    }

    private List<RouteProgress> rowsOf(long userId, long routeId) {
        return routeProgressMapper.selectList(new LambdaQueryWrapper<RouteProgress>()
                .eq(RouteProgress::getUserId, userId)
                .eq(RouteProgress::getRouteId, routeId));
    }

    /** R2 标记完成（真实 stageId；幂等；跨路线/非成员 → B3103）。 */
    @Transactional
    public void markDone(long userId, long routeId, long questionId) {
        RouteSnapDTO route = routeDirectory.requireStructure(routeId);
        if (route == null) {
            throw new BizException(ErrorCode.B3103);
        }
        Long stageId = RouteDirectory.stageOf(route, questionId);
        if (stageId == null) {
            // 契约语义：题目不属于该路线（404 B3103）
            throw new BizException(ErrorCode.B3103);
        }
        RouteProgress existing = routeProgressMapper.selectOne(new LambdaQueryWrapper<RouteProgress>()
                .eq(RouteProgress::getUserId, userId)
                .eq(RouteProgress::getQuestionId, questionId));
        if (existing != null) {
            if (existing.getRouteId() == null || existing.getRouteId() != routeId) {
                // 题目已挂在其他路线的进度下 → 契约 B3103
                throw new BizException(ErrorCode.B3103);
            }
            existing.setStageId(stageId);
            if (existing.getDone() != null && existing.getDone() == 1) {
                routeProgressMapper.updateById(existing); // 幂等（backfill 真实 stage）
                return;
            }
            existing.setDone(1);
            existing.setDoneAt(LocalDateTime.now());
            routeProgressMapper.updateById(existing);
            return;
        }
        RouteProgress row = new RouteProgress();
        row.setUserId(userId);
        row.setRouteId(routeId);
        row.setStageId(stageId);
        row.setQuestionId(questionId);
        row.setDone(1);
        row.setDoneAt(LocalDateTime.now());
        try {
            routeProgressMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 并发窗口兜底：唯一键冲突按幂等成功处理
        }
    }

    /** 用户全部路线进度行（L17 routeProgress 聚合）。 */
    public List<RouteProgress> listByUser(long userId) {
        return routeProgressMapper.selectList(new LambdaQueryWrapper<RouteProgress>()
                .eq(RouteProgress::getUserId, userId));
    }

    /**
     * 路线进度项解析（L17 routeProgress：真实名称 + 结构分母比例）。
     * 结构缺失（降级/路线已移除）→ 名称「路线 #id」+ 本地已知行分母（lenient 降级渲染）。
     */
    public List<WorkbenchRouteProgress> resolveWorkbenchProgress(long userId, int limit) {
        List<RouteProgress> rows = listByUser(userId);
        // routeId → [done, known]（本地已知行聚合，保序）
        Map<Long, long[]> byRoute = new LinkedHashMap<>();
        for (RouteProgress row : rows) {
            if (row.getRouteId() == null) {
                continue;
            }
            long[] agg = byRoute.computeIfAbsent(row.getRouteId(), k -> new long[2]);
            agg[1]++;
            if (row.getDone() != null && row.getDone() == 1) {
                agg[0]++;
            }
        }
        Map<Long, RouteSnapDTO> structures = routeDirectory.structures(byRoute.keySet());
        List<WorkbenchRouteProgress> items = new ArrayList<>();
        for (Map.Entry<Long, long[]> entry : byRoute.entrySet()) {
            long routeId = entry.getKey();
            long[] agg = entry.getValue();
            RouteSnapDTO structure = structures.get(routeId);
            String name;
            long total;
            if (structure != null) {
                name = structure.name() == null ? "路线 #" + routeId : structure.name();
                total = RouteDirectory.structureTotal(structure);
            } else {
                name = "路线 #" + routeId;
                total = agg[1];
            }
            if (total == 0) {
                continue; // 零除保护：无分母不输出
            }
            double doneRate = DashboardService.round1(agg[0] * 100.0 / total);
            items.add(new WorkbenchRouteProgress(routeId, name, doneRate));
            if (items.size() >= limit) {
                break;
            }
        }
        return items;
    }

    /** L17 路线进度项载体（routeId/name/doneRate）。 */
    public record WorkbenchRouteProgress(long routeId, String name, double doneRate) {
    }
}
