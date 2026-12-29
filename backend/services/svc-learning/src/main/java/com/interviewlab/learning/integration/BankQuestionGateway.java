package com.interviewlab.learning.integration;

import com.interviewlab.api.contract.client.BankInternalClient;
import com.interviewlab.api.contract.dto.QuestionBriefDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.api.contract.dto.RouteSnapDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * svc-learning → svc-bank 题目/路线快照网关（02 §6 / 04 §4）。
 *
 * <p>封装 BankInternalClient 的 envelope 解包、分批与降级语义：</p>
 * <ul>
 *   <li><b>写路径 fail-fast</b>（04 §4 快照写入时机）：收藏/加错/标记进度/建笔记的写路径
 *       先校验题目上架并取回快照字段，bank 失败（含降级 G5301 envelope / 硬异常）→
 *       整笔业务失败（503 G5301），保证快照不缺失；</li>
 *   <li><b>读路径降级渲染</b>（02 §6）：L1/L16/L17/L18 聚合读失败时调用方回落本地快照
 *       字段（q_title/q_difficulty/position_code），页面可渲染；</li>
 *   <li>分批上限 {@code #CHUNK}（bank 侧批量护栏内取保守值），id 去重保持入参序；
 *       briefs 分页扫描（L1）由调用方驱动分页、本网关逐页 fail-fast 解包。</li>
 * </ul>
 */
@Component
public class BankQuestionGateway {

    private static final Logger log = LoggerFactory.getLogger(BankQuestionGateway.class);

    /** 单次 B31 批量上限（bank 侧批量查询护栏内取保守值）。 */
    public static final int CHUNK = 200;

    /** 聚合读单用户题量上限（超出截断并 WARN——本地单用户数据量级远小于此）。 */
    public static final int MAX_ENRICH_TOTAL = 2000;

    /** briefs 分页扫描单页大小（PageReq size ≤100 同款上限）。 */
    public static final int BRIEFS_PAGE_SIZE = 100;

    private final BankInternalClient bankInternalClient;

    public BankQuestionGateway(BankInternalClient bankInternalClient) {
        this.bankInternalClient = bankInternalClient;
    }

    /**
     * 写路径：校验题目上架并取快照（fail-fast）。题目不存在/下架 → 404 B3101；
     * bank 不可用/降级 → 503 G5301（快照缺失保护）。
     */
    public QuestionSnapDTO requireOnShelf(Long questionId) {
        Map<Long, QuestionSnapDTO> snap = fetchSnapshots(List.of(questionId), true);
        QuestionSnapDTO dto = snap.get(questionId);
        if (dto == null || !Integer.valueOf(1).equals(dto.status())) {
            throw new BizException(ErrorCode.B3101);
        }
        return dto;
    }

    /**
     * 读路径批量拉取题目快照（降级渲染语义）：失败返回已拉到的部分 +
     * 空缺由调用方回落本地快照。返回 Map 按 id 索引（保持入参遍历序）。
     */
    public Map<Long, QuestionSnapDTO> fetchSnapshotsLenient(List<Long> questionIds) {
        return fetchSnapshots(questionIds, false);
    }

    /**
     * 路线结构批量（lenient）：bank 降级 → 空映射（调用方降级渲染）；
     * id 缺失（路线不存在/下架）→ 不在返回映射中。
     */
    public Map<Long, RouteSnapDTO> fetchRoutesLenient(Collection<Long> routeIds) {
        return fetchRoutes(routeIds, false);
    }

    /**
     * 路线结构批量（fail-fast，写路径 R2 用）：bank 降级/失败 → 503 G5301。
     */
    public Map<Long, RouteSnapDTO> requireRoutes(Collection<Long> routeIds) {
        return fetchRoutes(routeIds, true);
    }

    /**
     * 上架题简要分页单页（fail-fast 解包，L1 扫描驱动）：bank 降级/失败 → 503 G5301。
     */
    public PageVO<QuestionBriefDTO> briefsPage(String position, String category, int page, int size) {
        Result<PageVO<QuestionBriefDTO>> resp;
        try {
            resp = bankInternalClient.questionBriefs(position, category, page, size);
        } catch (Exception e) {
            log.warn("[learning] questionBriefs 调用异常（fail-fast）: {}", e.getMessage());
            throw new BizException(ErrorCode.G5301);
        }
        if (resp == null || !resp.isSuccess()) {
            log.warn("[learning] questionBriefs 降级/失败（fail-fast）: code={}",
                    resp != null ? resp.getCode() : "null");
            throw new BizException(ErrorCode.G5301);
        }
        return resp.getData() != null ? resp.getData() : new PageVO<>();
    }

    private Map<Long, QuestionSnapDTO> fetchSnapshots(List<Long> questionIds, boolean failFast) {
        // 去重保序，防重复 id 浪费配额
        LinkedHashMap<Long, Boolean> seen = new LinkedHashMap<>();
        for (Long id : questionIds) {
            if (id != null) {
                seen.put(id, Boolean.TRUE);
            }
        }
        List<Long> ids = new ArrayList<>(seen.keySet());
        Map<Long, QuestionSnapDTO> result = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return result;
        }
        if (ids.size() > MAX_ENRICH_TOTAL) {
            log.warn("[learning] 快照批量超上限截断: size={}, cap={}", ids.size(), MAX_ENRICH_TOTAL);
            ids = ids.subList(0, MAX_ENRICH_TOTAL);
        }
        for (int from = 0; from < ids.size(); from += CHUNK) {
            List<Long> batch = ids.subList(from, Math.min(from + CHUNK, ids.size()));
            String joined = joinIds(batch);
            Result<List<QuestionSnapDTO>> resp;
            try {
                resp = bankInternalClient.questionsBatch(joined);
            } catch (Exception e) {
                if (failFast) {
                    log.warn("[learning] B31 调用异常（fail-fast）: {}", e.getMessage());
                    throw new BizException(ErrorCode.G5301);
                }
                log.warn("[learning] B31 调用异常（降级渲染）: {}", e.getMessage());
                return result;
            }
            if (resp == null || !resp.isSuccess()) {
                if (failFast) {
                    log.warn("[learning] B31 降级/失败（fail-fast）: code={}",
                            resp != null ? resp.getCode() : "null");
                    throw new BizException(ErrorCode.G5301);
                }
                log.warn("[learning] B31 降级/失败（降级渲染）: code={}",
                        resp != null ? resp.getCode() : "null");
                return result;
            }
            if (resp.getData() != null) {
                for (QuestionSnapDTO dto : resp.getData()) {
                    if (dto != null && dto.id() != null) {
                        result.put(dto.id(), dto);
                    }
                }
            }
        }
        return result;
    }

    private Map<Long, RouteSnapDTO> fetchRoutes(Collection<Long> routeIds, boolean failFast) {
        LinkedHashMap<Long, Boolean> seen = new LinkedHashMap<>();
        for (Long id : routeIds) {
            if (id != null) {
                seen.put(id, Boolean.TRUE);
            }
        }
        if (seen.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Result<List<RouteSnapDTO>> resp;
        try {
            resp = bankInternalClient.routesBatch(joinIds(new ArrayList<>(seen.keySet())));
        } catch (Exception e) {
            if (failFast) {
                log.warn("[learning] routesBatch 调用异常（fail-fast）: {}", e.getMessage());
                throw new BizException(ErrorCode.G5301);
            }
            log.warn("[learning] routesBatch 调用异常（降级渲染）: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
        if (resp == null || !resp.isSuccess()) {
            if (failFast) {
                log.warn("[learning] routesBatch 降级/失败（fail-fast）: code={}",
                        resp != null ? resp.getCode() : "null");
                throw new BizException(ErrorCode.G5301);
            }
            log.warn("[learning] routesBatch 降级/失败（降级渲染）: code={}",
                    resp != null ? resp.getCode() : "null");
            return new LinkedHashMap<>();
        }
        Map<Long, RouteSnapDTO> result = new LinkedHashMap<>();
        if (resp.getData() != null) {
            for (RouteSnapDTO route : resp.getData()) {
                if (route != null && route.id() != null) {
                    result.put(route.id(), route);
                }
            }
        }
        return result;
    }

    private static String joinIds(List<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }
}
