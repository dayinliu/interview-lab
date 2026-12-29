package com.interviewlab.bank.admin;

import com.interviewlab.bank.dto.QuestionAdminDetailVO;
import com.interviewlab.bank.dto.QuestionAdminVO;
import com.interviewlab.bank.dto.QuestionSaveReq;
import com.interviewlab.bank.controller.HttpRequests;
import com.interviewlab.bank.service.QuestionAdminService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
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

import java.util.Map;

/**
 * 管理端题目管理（05 §5.4.2 B12~B17，ADMIN 档）。
 */
@RestController
@RequestMapping("/admin/questions")
@Validated
public class QuestionAdminController {

    private final QuestionAdminService questionAdminService;

    public QuestionAdminController(QuestionAdminService questionAdminService) {
        this.questionAdminService = questionAdminService;
    }

    /** B12 高密度列表：`PageReq&keyword&position&category&qStatus&qcStatus`。 */
    @GetMapping
    public Result<PageVO<QuestionAdminVO>> page(@Valid PageReq pageReq,
                                                @RequestParam(required = false)
                                                @Size(max = 50, message = "keyword 最长 50 字") String keyword,
                                                @RequestParam(required = false) String position,
                                                @RequestParam(required = false) String category,
                                                @RequestParam(name = "qStatus", required = false) Integer qStatus,
                                                @RequestParam(name = "qcStatus", required = false) Integer qcStatus) {
        AdminGuard.requireAdmin();
        return Result.ok(questionAdminService.adminPage(pageReq, keyword, position, category, qStatus, qcStatus));
    }

    /** B13 全字段编辑视图（含草稿）。 */
    @GetMapping("/{id}")
    public Result<QuestionAdminDetailVO> detail(@PathVariable long id) {
        AdminGuard.requireAdmin();
        return Result.ok(questionAdminService.adminDetail(id));
    }

    /** B14 手工建题（9 维 + 元数据；机检阻断 B1103 / 撞键 B4101）→ {id}。 */
    @PostMapping
    public Result<Map<String, Long>> create(@Valid @RequestBody QuestionSaveReq req,
                                            HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        return Result.ok(Map.of("id", questionAdminService.create(req, actor,
                HttpRequests.clientIp(request))));
    }

    /** B15 编辑（同 B14 全量覆盖；status/view_count 等库内字段保留）。 */
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable long id, @Valid @RequestBody QuestionSaveReq req,
                               HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        questionAdminService.update(id, req, actor, HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B16 状态流转（0/1/2；草稿 2→1 上架须过质检门禁否则 B1103）。 */
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(@PathVariable long id,
                                     @RequestParam Integer status,
                                     HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        questionAdminService.updateStatus(id, status, actor, HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** B17 物理删除（仅 status≠1 可删，上架中 B4104）。 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id, HttpServletRequest request) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        questionAdminService.delete(id, actor, HttpRequests.clientIp(request));
        return Result.ok();
    }
}
