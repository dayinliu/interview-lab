package com.interviewlab.learning.controller;

import com.interviewlab.learning.dto.NoteDetailVO;
import com.interviewlab.learning.dto.NoteSaveReq;
import com.interviewlab.learning.dto.NoteSavedVO;
import com.interviewlab.learning.dto.NoteVO;
import com.interviewlab.learning.dto.QuestionLearnVO;
import com.interviewlab.learning.dto.QuestionStateVO;
import com.interviewlab.learning.dto.ReadResultVO;
import com.interviewlab.learning.dto.RecordStatusReq;
import com.interviewlab.learning.dto.RecordVO;
import com.interviewlab.learning.service.CurrentUser;
import com.interviewlab.learning.service.LearnRecordService;
import com.interviewlab.learning.service.NoteService;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学习中心用户面（05 §5.4.4 L1/L5/L6/L7/L11/L12/L13/L20，前缀 /api/learning
 * 经网关 StripPrefix=2 → 根路径；登录档，服务端二次校验 CurrentUser）。
 * controller 只做参数校验与编排（03 §1），业务在 Service。
 */
@RestController
public class LearningController {

    private final LearnRecordService learnRecordService;
    private final NoteService noteService;

    public LearningController(LearnRecordService learnRecordService, NoteService noteService) {
        this.learnRecordService = learnRecordService;
        this.noteService = noteService;
    }

    /** L1 学习状态联合列表（learnStatus 必填枚举，非法 L1101）。 */
    @GetMapping("/questions")
    public Result<PageVO<QuestionLearnVO>> questions(@Valid PageReq pageReq,
                                                     @RequestParam("learnStatus") String learnStatus,
                                                     @RequestParam(value = "position",
                                                             required = false) String position,
                                                     @RequestParam(value = "category",
                                                             required = false) String category) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(learnRecordService.pageByLearnStatus(userId, pageReq, learnStatus, position, category));
    }

    /** L5 学习记录分页（status 0/1/2 可选，非法 L1101）。 */
    @GetMapping("/records")
    public Result<PageVO<RecordVO>> records(@Valid PageReq pageReq,
                                            @RequestParam(value = "status", required = false) Integer status,
                                            @RequestParam(value = "position",
                                                    required = false) String position) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(learnRecordService.page(userId, pageReq, status, position));
    }

    /** L6 改学习状态（D1：不增 readCount）。 */
    @PutMapping("/records/{questionId}")
    public Result<Void> setRecordStatus(@PathVariable("questionId") long questionId,
                                        @RequestBody RecordStatusReq req) {
        long userId = CurrentUser.requireUserId();
        learnRecordService.setStatus(userId, questionId, req.status());
        return Result.ok();
    }

    /** L7 阅读（readCount 唯一递增入口）。 */
    @PostMapping("/records/{questionId}/read")
    public Result<ReadResultVO> read(@PathVariable("questionId") long questionId) {
        long userId = CurrentUser.requireUserId();
        LearnRecordService.ReadOutcome outcome = learnRecordService.read(userId, questionId);
        return Result.ok(new ReadResultVO(outcome.readCount()));
    }

    /** L20 题目个人学习态（与 B5 并行请求，bank 零依赖）。 */
    @GetMapping("/questions/{questionId}/state")
    public Result<QuestionStateVO> questionState(@PathVariable("questionId") long questionId) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(learnRecordService.state(userId, questionId));
    }

    /** L11 笔记：单题（questionId 有值 → {noteId,content,updatedAt}，无则 404 L3101）。 */
    @GetMapping("/notes")
    public Result<?> notes(@RequestParam(value = "questionId", required = false) Long questionId,
                           @Valid PageReq pageReq) {
        long userId = CurrentUser.requireUserId();
        if (questionId != null) {
            return Result.ok(noteService.single(userId, questionId));
        }
        PageVO<NoteVO> page = noteService.page(userId, pageReq);
        return Result.ok(page);
    }

    /** L12 保存笔记（upsert，≤5000 字由 Bean Validation 兜底 G0101）。 */
    @PutMapping("/notes/{questionId}")
    public Result<NoteSavedVO> saveNote(@PathVariable("questionId") long questionId,
                                        @Valid @RequestBody NoteSaveReq req) {
        long userId = CurrentUser.requireUserId();
        return Result.ok(noteService.save(userId, questionId, req.content()));
    }

    /** L13 删除笔记（幂等物理删）。 */
    @DeleteMapping("/notes/{questionId}")
    public Result<Void> deleteNote(@PathVariable("questionId") long questionId) {
        long userId = CurrentUser.requireUserId();
        noteService.delete(userId, questionId);
        return Result.ok();
    }
}
