package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.dto.FavoriteVO;
import com.interviewlab.learning.entity.Favorite;
import com.interviewlab.learning.integration.BankQuestionGateway;
import com.interviewlab.learning.mapper.FavoriteMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 收藏（05 §5.4.4 L2~L4）。
 *
 * <p>写路径快照（04 §4）：L3 收藏先经 B31 校验题目上架（B3101）并同事务落
 * q_title/q_difficulty/position_code 快照；重复收藏 → 409 L4101（uk_user_question +
 * 显式预检双保险）。L4 删除幂等（05 §1 约定）。列表按 created_at DESC + id 兜底
 * 排序（D2 修复数据面：同秒收藏分页不丢行）。</p>
 */
@Service
public class FavoriteService {

    private final FavoriteMapper favoriteMapper;
    private final BankQuestionGateway bankQuestionGateway;

    public FavoriteService(FavoriteMapper favoriteMapper, BankQuestionGateway bankQuestionGateway) {
        this.favoriteMapper = favoriteMapper;
        this.bankQuestionGateway = bankQuestionGateway;
    }

    /** L2 收藏分页（position 可选按快照岗位过滤）。 */
    public PageVO<FavoriteVO> page(long userId, PageReq pageReq, String position) {
        LambdaQueryWrapper<Favorite> wrapper = new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(position != null && !position.isBlank(), Favorite::getPositionCode, position)
                .orderByDesc(Favorite::getCreatedAt)
                .orderByDesc(Favorite::getId);
        Page<Favorite> page = favoriteMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()), wrapper);
        List<FavoriteVO> list = page.getRecords().stream()
                .map(f -> new FavoriteVO(f.getQuestionId(), f.getQTitle(), f.getQDifficulty(),
                        f.getPositionCode(), f.getCreatedAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /** L3 收藏（重复 → 409 L4101；题目不存在/下架 → 404 B3101；bank 降级 → 503 G5301）。 */
    @Transactional
    public void add(long userId, long questionId) {
        QuestionSnapDTO snap = bankQuestionGateway.requireOnShelf(questionId);
        Favorite existing = favoriteMapper.selectOne(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getQuestionId, questionId));
        if (existing != null) {
            throw new BizException(ErrorCode.L4101);
        }
        Favorite favorite = new Favorite();
        favorite.setUserId(userId);
        favorite.setQuestionId(questionId);
        favorite.setQTitle(snap.title());
        favorite.setQDifficulty(snap.difficulty());
        favorite.setPositionCode(snap.positionCode());
        favorite.setCreatedAt(LocalDateTime.now());
        try {
            favoriteMapper.insert(favorite);
        } catch (DuplicateKeyException e) {
            // 并发双击预检窗口兜底：唯一键冲突语义仍归 L4101
            throw new BizException(ErrorCode.L4101);
        }
    }

    /** L4 取消收藏（幂等：目标不存在也成功，05 §1）。 */
    public void remove(long userId, long questionId) {
        favoriteMapper.delete(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getQuestionId, questionId));
    }

    /** 是否已收藏（L20 个人学习态用）。 */
    public boolean isFavorited(long userId, long questionId) {
        return favoriteMapper.selectCount(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getQuestionId, questionId)) > 0;
    }

    /** 最近收藏（L17 recentFavorites，按时间倒序 ×N）。 */
    public List<FavoriteVO> recent(long userId, int limit) {
        Page<Favorite> page = favoriteMapper.selectPage(new Page<>(1, limit, false),
                new LambdaQueryWrapper<Favorite>()
                        .eq(Favorite::getUserId, userId)
                        .orderByDesc(Favorite::getCreatedAt)
                        .orderByDesc(Favorite::getId));
        return page.getRecords().stream()
                .map(f -> new FavoriteVO(f.getQuestionId(), f.getQTitle(), f.getQDifficulty(),
                        f.getPositionCode(), f.getCreatedAt()))
                .toList();
    }

    /** 收藏总数（L16/L19）。 */
    public long countAll() {
        return favoriteMapper.selectCount(null);
    }

    /** 用户收藏总数。 */
    public long countByUser(long userId) {
        return favoriteMapper.selectCount(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId));
    }
}
