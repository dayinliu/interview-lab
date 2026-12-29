package com.interviewlab.exam.controller;

import com.interviewlab.exam.dto.AttemptBriefVO;
import com.interviewlab.exam.dto.AttemptDetailVO;
import com.interviewlab.exam.dto.AttemptStartVO;
import com.interviewlab.exam.dto.AbandonVO;
import com.interviewlab.exam.dto.AnswerSaveReq;
import com.interviewlab.exam.dto.PaperVO;
import com.interviewlab.exam.dto.RatingReq;
import com.interviewlab.exam.dto.RatingVO;
import com.interviewlab.exam.dto.ReportVO;
import com.interviewlab.exam.dto.SavedAtVO;
import com.interviewlab.exam.dto.SubmitVO;
import com.interviewlab.exam.service.AttemptService;
import com.interviewlab.exam.service.PaperAdminService;
import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 考试用户面（05 §5.4.5 E1~E9，前缀 /api/exam 经网关 StripPrefix=2 → 根路径；
 * 登录档，服务端二次校验）。controller 只做参数校验与编排（03 §1）。
 */
@RestController
public class ExamController {

    private final PaperAdminService paperAdminService;
    private final AttemptService attemptService;

    public ExamController(PaperAdminService paperAdminService, AttemptService attemptService) {
        this.paperAdminService = paperAdminService;
        this.attemptService = attemptService;
    }

    /** E1 试卷列表（登录档，仅上架）。 */
    @GetMapping("/papers")
    public Result<PageVO<PaperVO>> papers(@Valid PageReq pageReq,
                                          @RequestParam(value = "position",
                                                  required = false) String position) {
        requireUser();
        return Result.ok(paperAdminService.pageForUser(pageReq, position));
    }

    /** E2 开考（题面即开即得；重复开考 409 E4102）。 */
    @PostMapping("/papers/{id}/attempts")
    public Result<AttemptStartVO> startAttempt(@PathVariable("id") long id) {
        long userId = requireUser();
        return Result.ok(attemptService.start(userId, id));
    }

    /** E3 考试详情（非本人 404 E3101 防枚举）。 */
    @GetMapping("/attempts/{id}")
    public Result<AttemptDetailVO> attemptDetail(@PathVariable("id") long id) {
        long userId = requireUser();
        return Result.ok(attemptService.detail(userId, id));
    }

    /** E4 暂存作答（交卷后 409 E4101）。 */
    @PutMapping("/attempts/{id}/answers/{questionId}")
    public Result<SavedAtVO> saveAnswer(@PathVariable("id") long id,
                                        @PathVariable("questionId") long questionId,
                                        @Valid @RequestBody AnswerSaveReq req) {
        long userId = requireUser();
        java.time.LocalDateTime savedAt = attemptService.saveAnswer(userId, id, questionId, req.content());
        return Result.ok(new SavedAtVO(savedAt));
    }

    /** E5 自评（selfRating 0|1|2，越界 G0101）。 */
    @PutMapping("/attempts/{id}/answers/{questionId}/rating")
    public Result<RatingVO> rate(@PathVariable("id") long id,
                                 @PathVariable("questionId") long questionId,
                                 @Valid @RequestBody RatingReq req) {
        long userId = requireUser();
        return Result.ok(new RatingVO(attemptService.rate(userId, id, questionId, req.selfRating())));
    }

    /** E6 交卷（未评分按 0 计入；重复交卷 409 E4101）。 */
    @PostMapping("/attempts/{id}/submit")
    public Result<SubmitVO> submit(@PathVariable("id") long id) {
        long userId = requireUser();
        return Result.ok(attemptService.submit(userId, id));
    }

    /** E7 弃考。 */
    @PostMapping("/attempts/{id}/abandon")
    public Result<AbandonVO> abandon(@PathVariable("id") long id) {
        long userId = requireUser();
        return Result.ok(attemptService.abandon(userId, id));
    }

    /** E8 报告（分类得分率 + 明细）。 */
    @GetMapping("/attempts/{id}/report")
    public Result<ReportVO> report(@PathVariable("id") long id) {
        long userId = requireUser();
        return Result.ok(attemptService.report(userId, id));
    }

    /** E9 我的考试列表（status 枚举校验 G0101）。 */
    @GetMapping("/attempts")
    public Result<PageVO<AttemptBriefVO>> attempts(@Valid PageReq pageReq,
                                                   @RequestParam(value = "status",
                                                           required = false) String status) {
        long userId = requireUser();
        return Result.ok(attemptService.page(userId, pageReq, status));
    }

    private static long requireUser() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            // 网关登录必需路由的服务端二次校验（与 bank B6 同款）
            throw new BizException(ErrorCode.G0201);
        }
        return userId;
    }
}
