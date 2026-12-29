package com.interviewlab.learning.controller;

import com.interviewlab.learning.dto.GradeReq;
import com.interviewlab.learning.dto.GradeResultVO;
import com.interviewlab.learning.dto.ReviewTodayVO;
import com.interviewlab.learning.service.CurrentUser;
import com.interviewlab.learning.service.ReviewService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * SRS 复习用户面（05 §5.4.4 L14/L15，登录档）。
 * L15 rating 枚举外 → L1102；无进行中计划 → 404 L3101；算法边界单测覆盖（06 §2）。
 */
@RestController
public class ReviewController {

    private final ReviewService reviewService;

    public ReviewController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    /** L14 今日复习队列（≤50 条 + dueCount）。 */
    @GetMapping("/review/today")
    public Result<ReviewTodayVO> today() {
        long userId = CurrentUser.requireUserId();
        return Result.ok(reviewService.today(userId));
    }

    /** L15 复习评分（三档 0 忘/1 模糊/2 掌握 → SRS 七级推进）。 */
    @PostMapping("/review/{questionId}/grade")
    public Result<GradeResultVO> grade(@PathVariable("questionId") long questionId,
                                       @RequestBody GradeReq req) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(reviewService.grade(userId, questionId, req.rating()));
    }
}
