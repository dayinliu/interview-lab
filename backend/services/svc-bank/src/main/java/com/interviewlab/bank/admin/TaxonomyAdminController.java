package com.interviewlab.bank.admin;

import com.interviewlab.bank.controller.HttpRequests;
import com.interviewlab.bank.dto.CategorySaveReq;
import com.interviewlab.bank.dto.KnowledgeSaveReq;
import com.interviewlab.bank.dto.PositionSaveReq;
import com.interviewlab.bank.dto.TagSaveReq;
import com.interviewlab.bank.dto.TagVO;
import com.interviewlab.bank.integration.BankAuditReporter;
import com.interviewlab.bank.service.TaxonomyService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 体系管理（05 §5.4.2 B23~B26，ADMIN 档）：岗位/分类/知识点/标签（岗位是数据不是代码，01 §2）。
 * 全部写操作异步归口审计（02 §6；rev N2：B23~B26 与 QUESTION_* 同管道），
 * 上报失败仅 WARN 降级、不回滚业务。
 */
@RestController
@RequestMapping("/admin")
@Validated
public class TaxonomyAdminController {

    private final TaxonomyService taxonomyService;
    private final BankAuditReporter auditReporter;

    public TaxonomyAdminController(TaxonomyService taxonomyService, BankAuditReporter auditReporter) {
        this.taxonomyService = taxonomyService;
        this.auditReporter = auditReporter;
    }

    // ===== B23 岗位 =====

    /** B23 建岗位（code 唯一 B4105）→ {id}。 */
    @PostMapping("/positions")
    public Result<Map<String, Long>> createPosition(@Valid @RequestBody PositionSaveReq req,
                                                    HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        Long id = taxonomyService.createPosition(req);
        auditReporter.reportAsync(actor, "POSITION_CREATE", "position", id,
                Map.of("code", req.code()), HttpRequests.clientIp(request));
        return Result.ok(Map.of("id", id));
    }

    /** B23 编辑岗位（code 不变——路由锚点；B3102 不存在）。 */
    @PutMapping("/positions/{id}")
    public Result<Void> updatePosition(@PathVariable long id, @Valid @RequestBody PositionSaveReq req,
                                       HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.updatePosition(id, req);
        auditReporter.reportAsync(actor, "POSITION_UPDATE", "position", id,
                Map.of("name", req.name()), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B23 岗位状态（1 上架 0 隐藏）。 */
    @PutMapping("/positions/{id}/status")
    public Result<Void> updatePositionStatus(@PathVariable long id,
                                             @RequestParam @Min(0) @Max(1) Integer status,
                                             HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.updatePositionStatus(id, status);
        auditReporter.reportAsync(actor, "POSITION_STATUS", "position", id,
                Map.of("to", status), HttpRequests.clientIp(request));
        return Result.ok();
    }

    // ===== B24 分类 =====

    /** B24 建分类（岗位内 slug 唯一 B4105）→ {id}。 */
    @PostMapping("/categories")
    public Result<Map<String, Long>> createCategory(@Valid @RequestBody CategorySaveReq req,
                                                    HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        Long id = taxonomyService.createCategory(req.positionId(), req);
        auditReporter.reportAsync(actor, "CATEGORY_CREATE", "category", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok(Map.of("id", id));
    }

    /** B24 编辑分类。 */
    @PutMapping("/categories/{id}")
    public Result<Void> updateCategory(@PathVariable long id, @Valid @RequestBody CategorySaveReq req,
                                       HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.updateCategory(id, req);
        auditReporter.reportAsync(actor, "CATEGORY_UPDATE", "category", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B24 分类状态。 */
    @PutMapping("/categories/{id}/status")
    public Result<Void> updateCategoryStatus(@PathVariable long id,
                                             @RequestParam @Min(0) @Max(1) Integer status,
                                             HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.updateCategoryStatus(id, status);
        auditReporter.reportAsync(actor, "CATEGORY_STATUS", "category", id,
                Map.of("to", status), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B24 删分类（分类下仍有题目 B4103）。 */
    @DeleteMapping("/categories/{id}")
    public Result<Void> deleteCategory(@PathVariable long id, HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.deleteCategory(id);
        auditReporter.reportAsync(actor, "CATEGORY_DELETE", "category", id,
                Map.of(), HttpRequests.clientIp(request));
        return Result.ok();
    }

    // ===== B25 知识点 =====

    /** B25 建知识点（parentId=0 建根；≤2 级树）→ {id}。 */
    @PostMapping("/knowledge")
    public Result<Map<String, Long>> createKnowledge(@Valid @RequestBody KnowledgeSaveReq req,
                                                     HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        Long id = taxonomyService.createKnowledge(req);
        auditReporter.reportAsync(actor, "KNOWLEDGE_CREATE", "knowledge", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok(Map.of("id", id));
    }

    /** B25 编辑知识点。 */
    @PutMapping("/knowledge/{id}")
    public Result<Void> updateKnowledge(@PathVariable long id, @Valid @RequestBody KnowledgeSaveReq req,
                                        HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.updateKnowledge(id, req);
        auditReporter.reportAsync(actor, "KNOWLEDGE_UPDATE", "knowledge", id,
                Map.of("slug", req.slug()), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B25 删知识点（子节点重挂为根防孤儿）。 */
    @DeleteMapping("/knowledge/{id}")
    public Result<Void> deleteKnowledge(@PathVariable long id, HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.deleteKnowledge(id);
        auditReporter.reportAsync(actor, "KNOWLEDGE_DELETE", "knowledge", id,
                Map.of(), HttpRequests.clientIp(request));
        return Result.ok();
    }

    // ===== B26 标签 =====

    /** B26 建标签（岗位+type+名唯一 B4105）→ {id}。 */
    @PostMapping("/tags")
    public Result<Map<String, Long>> createTag(@Valid @RequestBody TagSaveReq req,
                                               HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        Long id = taxonomyService.createTag(req);
        auditReporter.reportAsync(actor, "TAG_CREATE", "tag", id,
                Map.of("name", req.name(), "type", req.type() == null ? "enterprise" : req.type()),
                HttpRequests.clientIp(request));
        return Result.ok(Map.of("id", id));
    }

    /** B26 编辑标签。 */
    @PutMapping("/tags/{id}")
    public Result<Void> updateTag(@PathVariable long id, @Valid @RequestBody TagSaveReq req,
                                  HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        taxonomyService.updateTag(id, req);
        auditReporter.reportAsync(actor, "TAG_UPDATE", "tag", id,
                Map.of("name", req.name()), HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B26 标签列表（type/position 过滤）。 */
    @GetMapping("/tags")
    public Result<List<TagVO>> tags(@RequestParam(required = false) String type,
                                    @RequestParam(required = false) String position) {
        AdminGuard.requireAdmin();
        return Result.ok(taxonomyService.listTags(type, position));
    }
}
