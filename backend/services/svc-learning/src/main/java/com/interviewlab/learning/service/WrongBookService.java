package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.dto.WrongVO;
import com.interviewlab.learning.entity.WrongBook;
import com.interviewlab.learning.integration.BankQuestionGateway;
import com.interviewlab.learning.mapper.WrongBookMapper;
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
 * 错题本（05 §5.4.4 L8~L10）。
 *
 * <p><b>D3 修复（06 §2 必测 + M3 门禁回归）</b>：L10 markLearned=true 在<b>同一事务</b>内
 * wrong_book.resolved=1 + learn_record.status=1/learned_at，两表状态一致；
 * markLearned=false 仅移出（本行物理删除，learn_record 不动）。</p>
 *
 * <p>L9 加错：bank 降级 fail-fast（G5301）；未解决重复加错 → 409 L4102（含并发
 * 预检-插入竞窗的唯一键兜底：DuplicateKeyException 同样映射 L4102，与 L3 收藏
 * L4101 兜底范式一致）；已解决题再加错 → 重开（resolved=0、wrong_count+1、
 * wrong_at=now）并同步 learn_record status=2（D1 约束：不触碰 readCount）。</p>
 *
 * <p><b>口径登记（rev-qual F10）</b>：L9 加错同步 learn_record.status=2 但<b>不入
 * SRS 复习计划</b>（L6 显式「待复习」才 ensurePlan）——错题本入口以错题重练为主，
 * SRS 计划由 L6 显式标记或 L15 评分分支驱动；两入口语义差异已在实现报告登记，
 * 如需对齐（L9 同步入队）须走 06 §4 changelog 拍板后变更。</p>
 */
@Service
public class WrongBookService {

    private final WrongBookMapper wrongBookMapper;
    private final BankQuestionGateway bankQuestionGateway;
    private final LearnRecordService learnRecordService;

    public WrongBookService(WrongBookMapper wrongBookMapper, BankQuestionGateway bankQuestionGateway,
                            LearnRecordService learnRecordService) {
        this.wrongBookMapper = wrongBookMapper;
        this.bankQuestionGateway = bankQuestionGateway;
        this.learnRecordService = learnRecordService;
    }

    /** L8 错题分页（resolved 缺省 0=未解决；传值仅允许 0/1，非法 G0101）。 */
    public PageVO<WrongVO> page(long userId, PageReq pageReq, Integer resolved) {
        if (resolved == null) {
            resolved = 0;
        }
        if (resolved != 0 && resolved != 1) {
            throw new BizException(ErrorCode.G0101);
        }
        Page<WrongBook> page = wrongBookMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()),
                new LambdaQueryWrapper<WrongBook>()
                        .eq(WrongBook::getUserId, userId)
                        .eq(WrongBook::getResolved, resolved)
                        .orderByDesc(WrongBook::getWrongAt)
                        .orderByDesc(WrongBook::getId));
        List<WrongVO> list = page.getRecords().stream()
                .map(w -> new WrongVO(w.getQuestionId(), w.getQTitle(), w.getQDifficulty(),
                        w.getWrongCount(), w.getWrongAt(), w.getResolved()))
                .toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /** L9 加错（未解决重复 → 409 L4102；同步 learn_record.status=2）。 */
    @Transactional
    public void add(long userId, long questionId) {
        QuestionSnapDTO snap = bankQuestionGateway.requireOnShelf(questionId);
        WrongBook existing = findByUserAndQuestion(userId, questionId);
        LocalDateTime now = LocalDateTime.now();
        if (existing != null) {
            if (existing.getResolved() != null && existing.getResolved() == 0) {
                throw new BizException(ErrorCode.L4102);
            }
            // 已解决题再加错 → 重开
            existing.setResolved(0);
            existing.setWrongCount((existing.getWrongCount() == null ? 0 : existing.getWrongCount()) + 1);
            existing.setWrongAt(now);
            wrongBookMapper.updateById(existing);
        } else {
            WrongBook wrong = new WrongBook();
            wrong.setUserId(userId);
            wrong.setQuestionId(questionId);
            wrong.setQTitle(snap.title());
            wrong.setQDifficulty(snap.difficulty());
            wrong.setPositionCode(snap.positionCode());
            wrong.setWrongCount(1);
            wrong.setResolved(0);
            wrong.setWrongAt(now);
            try {
                wrongBookMapper.insert(wrong);
            } catch (DuplicateKeyException e) {
                // 并发双击预检窗口兜底（uk_user_question）：唯一键冲突语义仍归 L4102
                throw new BizException(ErrorCode.L4102);
            }
        }
        // 契约：同步 learn_record.status=2（D1：不触碰 readCount）
        learnRecordService.upsertStatusForSnapshot(userId, snap, LearnRecordService.STATUS_REVIEWING, false);
    }

    /**
     * L10 移出错题本（幂等）。
     * markLearned=true（默认，D3）：同事务 resolved=1 + learn_record.status=1/learned_at；
     * false：仅移出（物理删除），learn_record 不动。
     */
    @Transactional
    public void remove(long userId, long questionId, boolean markLearned) {
        WrongBook existing = findByUserAndQuestion(userId, questionId);
        if (existing == null) {
            return; // DELETE 幂等（05 §1）
        }
        if (markLearned) {
            existing.setResolved(1);
            wrongBookMapper.updateById(existing);
            // D3：同事务同步 learn_record（无记录则建，带快照；已学时间仅在首次落）。
            // 快照取自 wrong_book 本地快照（04 §4 快照只读）——移出动作不依赖 bank 可用性
            QuestionSnapDTO snap = new QuestionSnapDTO(existing.getQuestionId(), existing.getQTitle(),
                    existing.getQDifficulty(), existing.getPositionCode(), null, null, 1);
            learnRecordService.upsertStatusForSnapshot(userId, snap, LearnRecordService.STATUS_LEARNED, true);
        } else {
            wrongBookMapper.deleteById(existing.getId());
        }
    }

    /** 未解决错题数（L16/L19）。 */
    public long countOpen() {
        return wrongBookMapper.selectCount(new LambdaQueryWrapper<WrongBook>()
                .eq(WrongBook::getResolved, 0));
    }

    /** 错题总数（L19 wrongTotal：全量记录数）。 */
    public long countAll() {
        return wrongBookMapper.selectCount(null);
    }

    public WrongBook findByUserAndQuestion(long userId, long questionId) {
        return wrongBookMapper.selectOne(new LambdaQueryWrapper<WrongBook>()
                .eq(WrongBook::getUserId, userId)
                .eq(WrongBook::getQuestionId, questionId));
    }
}
