package com.interviewlab.learning.controller;

import com.interviewlab.learning.dto.RouteProgressVO;
import com.interviewlab.learning.service.CurrentUser;
import com.interviewlab.learning.service.RouteProgressService;
import com.interviewlab.common.web.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学习路线进度（05 §5.4.3 R1/R2，登录档）。
 * 内容面在 svc-bank（B8/B9），本服务只承载进度；R2 跨路线冲突 → 404 B3103。
 */
@RestController
public class RouteProgressController {

    private final RouteProgressService routeProgressService;

    public RouteProgressController(RouteProgressService routeProgressService) {
        this.routeProgressService = routeProgressService;
    }

    /** R1 路线进度（{routeId,doneCount,total,stages[]}）。 */
    @GetMapping("/routes/{routeId}/progress")
    public Result<RouteProgressVO> progress(@PathVariable("routeId") long routeId) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(routeProgressService.progress(userId, routeId));
    }

    /** R2 标记路线题目完成（幂等；跨路线 → B3103）。 */
    @PostMapping("/routes/{routeId}/questions/{questionId}/done")
    public Result<Void> markDone(@PathVariable("routeId") long routeId,
                                 @PathVariable("questionId") long questionId) {
        long userId = CurrentUser.requireUserId();
        routeProgressService.markDone(userId, routeId, questionId);
        return Result.ok();
    }
}
