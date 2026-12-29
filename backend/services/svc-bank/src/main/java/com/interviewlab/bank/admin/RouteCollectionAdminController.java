package com.interviewlab.bank.admin;

import com.interviewlab.bank.controller.HttpRequests;
import com.interviewlab.bank.dto.AddedVO;
import com.interviewlab.bank.dto.CollectionSaveReq;
import com.interviewlab.bank.dto.QuestionIdsReq;
import com.interviewlab.bank.dto.RouteSaveReq;
import com.interviewlab.bank.dto.RouteStageSaveReq;
import com.interviewlab.bank.integration.BankAuditReporter;
import com.interviewlab.bank.service.RouteCollectionService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 路线与题单内容管理（05 §5.4.2 B27~B30，ADMIN 档；内容归 bank、进度归 learning，02 §8）。
 * 全部写操作异步归口审计（02 §6；rev N2 收口），上报失败仅 WARN 降级、不回滚业务。
 */
@RestController
@RequestMapping("/admin")
@Validated
public class RouteCollectionAdminController {

    private final RouteCollectionService routeCollectionService;
    private final BankAuditReporter auditReporter;

    public RouteCollectionAdminController(RouteCollectionService routeCollectionService,
                                          BankAuditReporter auditReporter) {
        this.routeCollectionService = routeCollectionService;
        this.auditReporter = auditReporter;
    }

    // ===== B27 路线 =====

    /** B27 建路线（岗位内 slug 唯一 B4105）→ {id}。 */
    @PostMapping("/routes")
    public Result<Map<String, Long>> createRoute(@Valid @RequestBody RouteSaveReq req,
                                                 HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        Long id = routeCollectionService.createRoute(req);
        auditReporter.reportAsync(actor, "ROUTE_CREATE", "route", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok(Map.of("id", id));
    }

    /** B27 编辑路线。 */
    @PutMapping("/routes/{id}")
    public Result<Void> updateRoute(@PathVariable long id, @Valid @RequestBody RouteSaveReq req,
                                    HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.updateRoute(id, req);
        auditReporter.reportAsync(actor, "ROUTE_UPDATE", "route", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B27 路线状态。 */
    @PutMapping("/routes/{id}/status")
    public Result<Void> updateRouteStatus(@PathVariable long id,
                                          @RequestParam @Min(0) @Max(1) Integer status,
                                          HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.updateRouteStatus(id, status);
        auditReporter.reportAsync(actor, "ROUTE_STATUS", "route", id,
                Map.of("to", status), HttpRequests.clientIp(request));
        return Result.ok();
    }

    // ===== B28 阶段 =====

    /** B28 建阶段 → {id}（路线不存在 B3103）。 */
    @PostMapping("/routes/{id}/stages")
    public Result<Map<String, Long>> createStage(@PathVariable long id,
                                                 @Valid @RequestBody RouteStageSaveReq req,
                                                 HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        Long stageId = routeCollectionService.createStage(id, req);
        auditReporter.reportAsync(actor, "ROUTE_STAGE_CREATE", "route_stage", stageId,
                Map.of("routeId", id, "name", req.name()), HttpRequests.clientIp(request));
        return Result.ok(Map.of("id", stageId));
    }

    /** B28 编辑阶段。 */
    @PutMapping("/routes/stages/{id}")
    public Result<Void> updateStage(@PathVariable long id, @Valid @RequestBody RouteStageSaveReq req,
                                    HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.updateStage(id, req);
        auditReporter.reportAsync(actor, "ROUTE_STAGE_UPDATE", "route_stage", id,
                Map.of("name", req.name()), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B28 删阶段（阶段题目序列随删）。 */
    @DeleteMapping("/routes/stages/{id}")
    public Result<Void> deleteStage(@PathVariable long id, HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.deleteStage(id);
        auditReporter.reportAsync(actor, "ROUTE_STAGE_DELETE", "route_stage", id,
                Map.of(), HttpRequests.clientIp(request));
        return Result.ok();
    }

    // ===== B29 阶段条目 =====

    /** B29 批量追加：{questionIds:[…]} → {added}（去重后新增数；题目不存在 B3101）。 */
    @PostMapping("/routes/stages/{id}/items")
    public Result<AddedVO> addStageItems(@PathVariable long id, @Valid @RequestBody QuestionIdsReq req,
                                         HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        AddedVO added = routeCollectionService.addStageItems(id, req);
        auditReporter.reportAsync(actor, "ROUTE_STAGE_ITEMS_ADD", "route_stage", id,
                Map.of("added", added.added(), "requested", req.questionIds().size()),
                HttpRequests.clientIp(request));
        return Result.ok(added);
    }

    /** B29 删条目（幂等删除语义例外：条目不存在 404 B3103，与 DELETE 幂等约定差异见 05 B29 特有码）。 */
    @DeleteMapping("/routes/stages/items/{id}")
    public Result<Void> deleteStageItem(@PathVariable long id, HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.deleteStageItem(id);
        auditReporter.reportAsync(actor, "ROUTE_STAGE_ITEM_DELETE", "route_stage_item", id,
                Map.of(), HttpRequests.clientIp(request));
        return Result.ok();
    }

    // ===== B30 题单 =====

    /** B30 建题单 → {id}。 */
    @PostMapping("/collections")
    public Result<Map<String, Long>> createCollection(@Valid @RequestBody CollectionSaveReq req,
                                                      HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        Long id = routeCollectionService.createCollection(req);
        auditReporter.reportAsync(actor, "COLLECTION_CREATE", "collection", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok(Map.of("id", id));
    }

    /** B30 编辑题单。 */
    @PutMapping("/collections/{id}")
    public Result<Void> updateCollection(@PathVariable long id, @Valid @RequestBody CollectionSaveReq req,
                                         HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.updateCollection(id, req);
        auditReporter.reportAsync(actor, "COLLECTION_UPDATE", "collection", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B30 题单状态。 */
    @PutMapping("/collections/{id}/status")
    public Result<Void> updateCollectionStatus(@PathVariable long id,
                                               @RequestParam @Min(0) @Max(1) Integer status,
                                               HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.updateCollectionStatus(id, status);
        auditReporter.reportAsync(actor, "COLLECTION_STATUS", "collection", id,
                Map.of("to", status), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B30 题单批量追加 → {added}。 */
    @PostMapping("/collections/{id}/items")
    public Result<AddedVO> addCollectionItems(@PathVariable long id,
                                              @Valid @RequestBody QuestionIdsReq req,
                                              HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        AddedVO added = routeCollectionService.addCollectionItems(id, req);
        auditReporter.reportAsync(actor, "COLLECTION_ITEMS_ADD", "collection", id,
                Map.of("added", added.added(), "requested", req.questionIds().size()),
                HttpRequests.clientIp(request));
        return Result.ok(added);
    }

    /** B30 删题单条目。 */
    @DeleteMapping("/collections/items/{id}")
    public Result<Void> deleteCollectionItem(@PathVariable long id, HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        routeCollectionService.deleteCollectionItem(id);
        auditReporter.reportAsync(actor, "COLLECTION_ITEM_DELETE", "collection_item", id,
                Map.of(), HttpRequests.clientIp(request));
        return Result.ok();
    }
}
