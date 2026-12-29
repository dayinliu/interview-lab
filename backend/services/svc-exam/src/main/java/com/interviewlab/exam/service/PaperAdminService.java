package com.interviewlab.exam.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.exam.dto.PaperAdminVO;
import com.interviewlab.exam.dto.PaperCreateReq;
import com.interviewlab.exam.dto.PaperCreatedVO;
import com.interviewlab.exam.dto.PaperVO;
import com.interviewlab.exam.dto.RegeneratedVO;
import com.interviewlab.exam.entity.ExamAttempt;
import com.interviewlab.exam.entity.ExamPaper;
import com.interviewlab.exam.entity.PaperQuestion;
import com.interviewlab.exam.integration.ExamAuditReporter;
import com.interviewlab.exam.mapper.ExamAttemptMapper;
import com.interviewlab.exam.mapper.ExamPaperMapper;
import com.interviewlab.exam.mapper.PaperQuestionMapper;
import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 试卷管理（05 §5.4.5 E1/E10/E11/E12；服务端二次校验 AdminGuard，05 §2 双保险）。
 *
 * <p>E11 快照隔离：重抽仅替换 paper_question，进行中 attempt 的答题快照
 * （attempt_answer，开考时复制）不受影响（05 E11 契约）。
 * DELETE 有引用 → 409 E4103（可下架替代）。管理写操作异步审计上报 O7。</p>
 */
@Service
public class PaperAdminService {

    private static final Logger log = LoggerFactory.getLogger(PaperAdminService.class);

    private final ExamPaperMapper examPaperMapper;
    private final PaperQuestionMapper paperQuestionMapper;
    private final ExamAttemptMapper examAttemptMapper;
    private final PaperAssembler paperAssembler;
    private final ExamAuditReporter auditReporter;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PaperAdminService(ExamPaperMapper examPaperMapper, PaperQuestionMapper paperQuestionMapper,
                             ExamAttemptMapper examAttemptMapper, PaperAssembler paperAssembler,
                             ExamAuditReporter auditReporter) {
        this.examPaperMapper = examPaperMapper;
        this.paperQuestionMapper = paperQuestionMapper;
        this.examAttemptMapper = examAttemptMapper;
        this.paperAssembler = paperAssembler;
        this.auditReporter = auditReporter;
    }

    /** E1 用户面试卷列表（仅上架；position code 过滤）。 */
    public PageVO<PaperVO> pageForUser(PageReq pageReq, String position) {
        Page<ExamPaper> page = examPaperMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()),
                new LambdaQueryWrapper<ExamPaper>()
                        .eq(ExamPaper::getStatus, 1)
                        .eq(position != null && !position.isBlank(), ExamPaper::getPositionCode, position)
                        .orderByDesc(ExamPaper::getId));
        List<PaperVO> list = page.getRecords().stream().map(PaperAdminService::toPaperVO).toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /** E12 管理端试卷列表（全状态；position/status 过滤）。 */
    public PageVO<PaperAdminVO> pageForAdmin(PageReq pageReq, String position, Integer status) {
        Page<ExamPaper> page = examPaperMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()),
                new LambdaQueryWrapper<ExamPaper>()
                        .eq(position != null && !position.isBlank(), ExamPaper::getPositionCode, position)
                        .eq(status != null, ExamPaper::getStatus, status)
                        .orderByDesc(ExamPaper::getId));
        List<PaperAdminVO> list = page.getRecords().stream()
                .map(p -> new PaperAdminVO(p.getId(), p.getName(), p.getMode(), p.getPositionCode(),
                        p.getTotalCount(), p.getDurationMin(), p.getStatus(), p.getCreatedAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /** E10 创建试卷（创建即校验题源充足，不足 400 E1101 指明缺口）。 */
    @Transactional
    public PaperCreatedVO create(PaperCreateReq req) {
        UserPrincipal actor = UserContext.get();
        // 一次完成校验+岗位解析+抽样（rev-qual F12：消除 validate×2/positions Feign×2）
        PaperAssembler.Assembled assembled = paperAssembler.assembleWithPosition(req.positionId(), req);
        List<PaperQuestion> questions = assembled.questions();

        ExamPaper paper = new ExamPaper();
        paper.setPositionId(req.positionId());
        paper.setPositionCode(assembled.positionCode());
        paper.setName(req.name());
        paper.setMode(PaperAssembler.normalizedMode(req));
        paper.setConfig(toJson(req));
        paper.setTotalCount(questions.size());
        paper.setDurationMin(req.config().durationMin());
        paper.setStatus(1);
        paper.setCreatedBy(actor != null ? actor.userId() : null);
        examPaperMapper.insert(paper);

        attachQuestions(paper.getId(), questions);
        audit(actor, "PAPER_CREATE", paper.getId(),
                Map.of("name", safeName(req), "totalCount", questions.size()));
        return new PaperCreatedVO(paper.getId(), questions.size());
    }

    /** E11 重抽（快照隔离：进行中 attempt 不受影响）。 */
    @Transactional
    public RegeneratedVO regenerate(long paperId) {
        UserPrincipal actor = UserContext.get();
        ExamPaper paper = requirePaper(paperId);
        PaperCreateReq req = fromJson(paper);
        List<PaperQuestion> questions = paperAssembler.assemble(req.positionId(), req);
        // 快照隔离核心：只替换 paper_question；attempt_answer 为开考时复制，不动
        paperQuestionMapper.delete(new LambdaQueryWrapper<PaperQuestion>()
                .eq(PaperQuestion::getPaperId, paperId));
        attachQuestions(paperId, questions);
        paper.setTotalCount(questions.size());
        examPaperMapper.updateById(paper);
        audit(actor, "PAPER_REGENERATE", paperId, Map.of("questionCount", questions.size()));
        return new RegeneratedVO(questions.size());
    }

    /** E12 编辑（同 E10 校验，重抽题目集；一次校验+解析+抽样）。 */
    @Transactional
    public void update(long paperId, PaperCreateReq req) {
        UserPrincipal actor = UserContext.get();
        ExamPaper paper = requirePaper(paperId);
        PaperAssembler.Assembled assembled = paperAssembler.assembleWithPosition(req.positionId(), req);
        List<PaperQuestion> questions = assembled.questions();

        paper.setPositionId(req.positionId());
        paper.setPositionCode(assembled.positionCode());
        paper.setName(req.name());
        paper.setMode(PaperAssembler.normalizedMode(req));
        paper.setConfig(toJson(req));
        paper.setTotalCount(questions.size());
        paper.setDurationMin(req.config().durationMin());
        examPaperMapper.updateById(paper);

        paperQuestionMapper.delete(new LambdaQueryWrapper<PaperQuestion>()
                .eq(PaperQuestion::getPaperId, paperId));
        attachQuestions(paperId, questions);
        audit(actor, "PAPER_UPDATE", paperId,
                Map.of("name", safeName(req), "totalCount", questions.size()));
    }

    /** E12 上/下架（status 0/1；G0101 由 @Min/@Max 兜底）。 */
    @Transactional
    public void changeStatus(long paperId, Integer status) {
        UserPrincipal actor = UserContext.get();
        ExamPaper paper = requirePaper(paperId);
        if (status == null || status < 0 || status > 1) {
            throw new BizException(ErrorCode.G0101);
        }
        paper.setStatus(status);
        examPaperMapper.updateById(paper);
        audit(actor, "PAPER_STATUS", paperId, Map.of("status", status));
    }

    /** E12 删除（有 attempt 引用 → 409 E4103；可下架替代）。 */
    @Transactional
    public void delete(long paperId) {
        UserPrincipal actor = UserContext.get();
        requirePaper(paperId);
        long referenced = examAttemptMapper.selectCount(new LambdaQueryWrapper<ExamAttempt>()
                .eq(ExamAttempt::getPaperId, paperId));
        if (referenced > 0) {
            throw new BizException(ErrorCode.E4103);
        }
        examPaperMapper.deleteById(paperId);
        paperQuestionMapper.delete(new LambdaQueryWrapper<PaperQuestion>()
                .eq(PaperQuestion::getPaperId, paperId));
        audit(actor, "PAPER_DELETE", paperId, Map.of());
    }

    // ---- 内部 ----

    ExamPaper requirePaper(long paperId) {
        ExamPaper paper = examPaperMapper.selectById(paperId);
        if (paper == null) {
            throw new BizException(ErrorCode.E3101);
        }
        return paper;
    }

    private void attachQuestions(long paperId, List<PaperQuestion> questions) {
        for (PaperQuestion row : questions) {
            row.setPaperId(paperId);
            paperQuestionMapper.insert(row);
        }
    }

    private void audit(UserPrincipal actor, String action, long paperId, Map<String, Object> detail) {
        auditReporter.reportAsync(actor, action, paperId, detail, null);
    }

    private String toJson(PaperCreateReq req) {
        try {
            return objectMapper.writeValueAsString(req);
        } catch (Exception e) {
            throw new BizException(ErrorCode.E1101, "组卷配置序列化失败");
        }
    }

    private PaperCreateReq fromJson(ExamPaper paper) {
        try {
            return objectMapper.readValue(paper.getConfig(), PaperCreateReq.class);
        } catch (Exception e) {
            log.error("[exam] 组卷配置反序列化失败: paperId={}", paper.getId(), e);
            throw new BizException(ErrorCode.E3101);
        }
    }

    private static String safeName(PaperCreateReq req) {
        String name = req.name();
        return name != null && name.length() > 100 ? name.substring(0, 100) : name;
    }

    private static PaperVO toPaperVO(ExamPaper paper) {
        return new PaperVO(paper.getId(), paper.getName(), paper.getMode(),
                paper.getTotalCount(), paper.getDurationMin(), paper.getPositionCode());
    }
}
