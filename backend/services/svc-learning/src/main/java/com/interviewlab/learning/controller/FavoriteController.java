package com.interviewlab.learning.controller;

import com.interviewlab.learning.dto.FavoriteVO;
import com.interviewlab.learning.service.CurrentUser;
import com.interviewlab.learning.service.FavoriteService;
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
 * 收藏用户面（05 §5.4.4 L2~L4，登录档）。
 * L3 重复收藏 409 L4101、题目不存在/下架 404 B3101、bank 降级 503 G5301（fail-fast 快照保护）；
 * L4 删除幂等（05 §1）。
 */
@RestController
public class FavoriteController {

    private final FavoriteService favoriteService;

    public FavoriteController(FavoriteService favoriteService) {
        this.favoriteService = favoriteService;
    }

    /** L2 收藏分页（D2 修复数据面：created_at DESC + id 兜底，第 2 页不丢行）。 */
    @GetMapping("/favorites")
    public Result<PageVO<FavoriteVO>> favorites(@Valid PageReq pageReq,
                                                @RequestParam(value = "position",
                                                        required = false) String position) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(favoriteService.page(userId, pageReq, position));
    }

    /** L3 收藏。 */
    @PostMapping("/favorites/{questionId}")
    public Result<Void> addFavorite(@PathVariable("questionId") long questionId) {
        long userId = CurrentUser.requireUserId();
        favoriteService.add(userId, questionId);
        return Result.ok();
    }

    /** L4 取消收藏（幂等）。 */
    @DeleteMapping("/favorites/{questionId}")
    public Result<Void> removeFavorite(@PathVariable("questionId") long questionId) {
        long userId = CurrentUser.requireUserId();
        favoriteService.remove(userId, questionId);
        return Result.ok();
    }
}
