package com.interviewlab.learning.controller;

import com.interviewlab.learning.dto.WrongVO;
import com.interviewlab.learning.service.CurrentUser;
import com.interviewlab.learning.service.WrongBookService;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 错题本用户面（05 §5.4.4 L8~L10，登录档）。
 * L9 未解决重复加错 409 L4102；L10 D3 事务一致性（resolved=1 + learn_record.status=1/learned_at）。
 */
@RestController
public class WrongBookController {

    private final WrongBookService wrongBookService;

    public WrongBookController(WrongBookService wrongBookService) {
        this.wrongBookService = wrongBookService;
    }

    /** L8 错题分页（resolved 缺省 0=未解决）。 */
    @GetMapping("/wrong")
    public Result<PageVO<WrongVO>> wrong(@Valid PageReq pageReq,
                                         @RequestParam(value = "resolved",
                                                 required = false) Integer resolved) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(wrongBookService.page(userId, pageReq, resolved));
    }

    /** L9 加错（同步 learn_record.status=2）。 */
    @PostMapping("/wrong/{questionId}")
    public Result<Void> addWrong(@PathVariable("questionId") long questionId) {
        long userId = CurrentUser.requireUserId();
        wrongBookService.add(userId, questionId);
        return Result.ok();
    }

    /** L10 移出错题本（markLearned 默认 true，D3 事务内两表一致）。 */
    @DeleteMapping("/wrong/{questionId}")
    public Result<Void> removeWrong(@PathVariable("questionId") long questionId,
                                    @RequestParam(value = "markLearned",
                                            defaultValue = "true") boolean markLearned) {
        long userId = CurrentUser.requireUserId();
        wrongBookService.remove(userId, questionId, markLearned);
        return Result.ok();
    }
}
