package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.learning.dto.NoteDetailVO;
import com.interviewlab.learning.dto.NoteSavedVO;
import com.interviewlab.learning.dto.NoteVO;
import com.interviewlab.learning.entity.Note;
import com.interviewlab.learning.integration.BankQuestionGateway;
import com.interviewlab.learning.mapper.NoteMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 题目笔记（05 §5.4.4 L11~L13）。
 *
 * <p>L12 upsert（uk_user_question 每题一篇）；写路径 bank 快照 fail-fast（04 §4）；
 * L13 物理删幂等（04 §2 用户个人数据策略）。列表按 updated_at 倒序。</p>
 */
@Service
public class NoteService {

    private final NoteMapper noteMapper;
    private final BankQuestionGateway bankQuestionGateway;

    public NoteService(NoteMapper noteMapper, BankQuestionGateway bankQuestionGateway) {
        this.noteMapper = noteMapper;
        this.bankQuestionGateway = bankQuestionGateway;
    }

    /** L11 单题笔记（无 → 404 L3101）。 */
    public NoteDetailVO single(long userId, long questionId) {
        Note note = findByUserAndQuestion(userId, questionId);
        if (note == null) {
            throw new BizException(ErrorCode.L3101);
        }
        return new NoteDetailVO(note.getId(), note.getContent(), note.getUpdatedAt());
    }

    /** L11 笔记列表分页。 */
    public PageVO<NoteVO> page(long userId, PageReq pageReq) {
        Page<Note> page = noteMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()),
                new LambdaQueryWrapper<Note>()
                        .eq(Note::getUserId, userId)
                        .orderByDesc(Note::getUpdatedAt)
                        .orderByDesc(Note::getId));
        List<NoteVO> list = page.getRecords().stream()
                .map(n -> new NoteVO(n.getQuestionId(), n.getQTitle(), n.getPositionCode(),
                        n.getContent(), n.getUpdatedAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /** L12 保存笔记（upsert → {noteId}）。 */
    @Transactional
    public NoteSavedVO save(long userId, long questionId, String content) {
        QuestionSnapDTO snap = bankQuestionGateway.requireOnShelf(questionId);
        Note note = findByUserAndQuestion(userId, questionId);
        if (note == null) {
            note = new Note();
            note.setUserId(userId);
            note.setQuestionId(questionId);
            note.setQTitle(snap.title());
            note.setPositionCode(snap.positionCode());
            note.setContent(content);
            noteMapper.insert(note);
        } else {
            note.setContent(content);
            noteMapper.updateById(note);
        }
        return new NoteSavedVO(note.getId());
    }

    /** L13 删除笔记（幂等物理删）。 */
    public void delete(long userId, long questionId) {
        noteMapper.delete(new LambdaQueryWrapper<Note>()
                .eq(Note::getUserId, userId)
                .eq(Note::getQuestionId, questionId));
    }

    /** 笔记总数（L16/L19）。 */
    public long countAll() {
        return noteMapper.selectCount(null);
    }

    public long countByUser(long userId) {
        return noteMapper.selectCount(new LambdaQueryWrapper<Note>().eq(Note::getUserId, userId));
    }

    public Note findByUserAndQuestion(long userId, long questionId) {
        return noteMapper.selectOne(new LambdaQueryWrapper<Note>()
                .eq(Note::getUserId, userId)
                .eq(Note::getQuestionId, questionId));
    }
}
