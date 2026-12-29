package com.interviewlab.bank.admin;

import com.interviewlab.bank.controller.HttpRequests;
import com.interviewlab.bank.dto.ImportBatchDetailVO;
import com.interviewlab.bank.dto.ImportBatchVO;
import com.interviewlab.bank.dto.ImportResultVO;
import com.interviewlab.bank.integration.BankAuditReporter;
import com.interviewlab.bank.service.ImportService;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartRequest;

import java.util.List;
import java.util.Map;

/**
 * v2 格式批量导入（05 §5.4.2 B18~B20，ADMIN 档；multipart files[]&dryRun）。
 * B18 导入为管理写操作：完成后异步归口审计 IMPORT_RUN（02 §6；rev N2 收口）。
 */
@RestController
@RequestMapping("/admin/import")
@Validated
public class ImportAdminController {

    private final ImportService importService;
    private final BankAuditReporter auditReporter;

    public ImportAdminController(ImportService importService, BankAuditReporter auditReporter) {
        this.importService = importService;
        this.auditReporter = auditReporter;
    }

    /**
     * B18 批量导入：multipart `files[]`（兼容裸 `files` 字段名）&`dryRun?=false` →
     * {batchId,fileCount,inserted,updated,skipped,errors[]}；处理中批次冲突 → 409 B4102。
     */
    @PostMapping
    public Result<ImportResultVO> importQuestions(MultipartRequest request,
                                                  @RequestParam(name = "dryRun", required = false,
                                                          defaultValue = "false") boolean dryRun,
                                                  HttpServletRequest httpRequest) {
        UserPrincipal actor = AdminGuard.requireAdmin();
        List<MultipartFile> files = request.getFiles("files[]");
        if (files.isEmpty()) {
            files = request.getFiles("files");
        }
        if (files.isEmpty()) {
            files = request.getFileMap().values().stream().toList();
        }
        if (files.isEmpty()) {
            // 无文件 → 参数校验失败（03 §5.3 通用码）
            return Result.fail(com.interviewlab.common.web.ErrorCode.G0101, "files[] 不能为空");
        }
        ImportResultVO result = importService.importFiles(files, dryRun, actor);
        auditReporter.reportAsync(actor, "IMPORT_RUN", "import_batch", result.batchId(),
                Map.of("dryRun", dryRun, "fileCount", result.fileCount(),
                        "inserted", result.inserted(), "updated", result.updated(),
                        "skipped", result.skipped(), "errors", result.errors().size()),
                HttpRequests.clientIp(httpRequest));
        return Result.ok(result);
    }

    /** B19 批次分页（倒序）。 */
    @GetMapping("/batches")
    public Result<PageVO<ImportBatchVO>> batches(@Valid PageReq pageReq) {
        AdminGuard.requireAdmin();
        return Result.ok(importService.batchPage(pageReq));
    }

    /** B20 批次详情（含 errorReport；B3104 不存在）。 */
    @GetMapping("/batches/{id}")
    public Result<ImportBatchDetailVO> batchDetail(@PathVariable long id) {
        AdminGuard.requireAdmin();
        return Result.ok(importService.batchDetail(id));
    }
}
