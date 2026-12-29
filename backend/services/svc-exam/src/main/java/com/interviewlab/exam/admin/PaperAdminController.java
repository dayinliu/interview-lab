package com.interviewlab.exam.admin;

import com.interviewlab.exam.dto.PaperAdminVO;
import com.interviewlab.exam.dto.PaperCreateReq;
import com.interviewlab.exam.dto.PaperCreatedVO;
import com.interviewlab.exam.dto.RegeneratedVO;
import com.interviewlab.exam.service.PaperAdminService;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 试卷管理面（05 §5.4.5 E10~E12，/admin/** 网关 RoleCheck + 服务端 AdminGuard 双保险）。
 * 类级 @Validated：@RequestParam 约束走 ConstraintViolationException → 400 G0101
 * （与 svc-bank TaxonomyAdminController 同款，规避 Spring 6.1 HandlerMethodValidation
 * 兜底 500）。
 */
@Validated
@RestController
public class PaperAdminController {

    private final PaperAdminService paperAdminService;

    public PaperAdminController(PaperAdminService paperAdminService) {
        this.paperAdminService = paperAdminService;
    }

    /** E10 创建试卷（创建即校验题源充足，不足 400 E1101 指明缺口）。 */
    @PostMapping("/admin/papers")
    public Result<PaperCreatedVO> create(@Valid @RequestBody PaperCreateReq req) {
        AdminGuard.requireAdmin();
        return Result.ok(paperAdminService.create(req));
    }

    /** E11 重抽题目（进行中 attempt 不受影响——快照隔离）。 */
    @PostMapping("/admin/papers/{id}/regenerate")
    public Result<RegeneratedVO> regenerate(@PathVariable("id") long id) {
        AdminGuard.requireAdmin();
        return Result.ok(paperAdminService.regenerate(id));
    }

    /** E12 管理端试卷列表。 */
    @GetMapping("/admin/papers")
    public Result<PageVO<PaperAdminVO>> page(@Valid PageReq pageReq,
                                             @RequestParam(value = "position",
                                                     required = false) String position,
                                             @RequestParam(value = "status",
                                                     required = false) Integer status) {
        AdminGuard.requireAdmin();
        return Result.ok(paperAdminService.pageForAdmin(pageReq, position, status));
    }

    /** E12 编辑试卷（同 E10 校验，重抽题目集）。 */
    @PutMapping("/admin/papers/{id}")
    public Result<Void> update(@PathVariable("id") long id, @Valid @RequestBody PaperCreateReq req) {
        AdminGuard.requireAdmin();
        paperAdminService.update(id, req);
        return Result.ok();
    }

    /** E12 上/下架（status 0/1；越界 G0101）。 */
    @PutMapping("/admin/papers/{id}/status")
    public Result<Void> changeStatus(@PathVariable("id") long id,
                                     @RequestParam("status") @Min(0) @Max(1) Integer status) {
        AdminGuard.requireAdmin();
        paperAdminService.changeStatus(id, status);
        return Result.ok();
    }

    /** E12 删除（有引用 → 409 E4103）。 */
    @DeleteMapping("/admin/papers/{id}")
    public Result<Void> delete(@PathVariable("id") long id) {
        AdminGuard.requireAdmin();
        paperAdminService.delete(id);
        return Result.ok();
    }
}
