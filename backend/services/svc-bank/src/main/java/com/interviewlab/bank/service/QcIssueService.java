package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.bank.dto.QcHandleReq;
import com.interviewlab.bank.dto.QcIssueVO;
import com.interviewlab.bank.entity.QcIssue;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.mapper.QcIssueMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.service.qc.QcVerdict;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 质检工作台（05 §5.4.2 B21/B22）+ 质检分与状态联动（07 §5 冻结口径）：
 *
 * <ul>
 *   <li>quality_score = max(0, 100 − Σ 未处理 issue 扣分)，severity 1 每条 −5、2 每条 −15
 *       （阻断题不入库，不入此口径）；issue 处理后重算；</li>
 *   <li>qc_status：机检完成无未处理 issue → 1 通过；存在未处理 issue → 2 有问题
 *       （0 待检仅存在于机检执行窗口）；</li>
 *   <li>上架门禁（B16）：任意非上架态 →1 须 qc_status=1 且 quality_score ≥80 → B1103。</li>
 * </ul>
 */
@Service
public class QcIssueService implements BankInternalService.QcIssueStatsPort {

    /** 上架质检分门禁（07 §5：quality_score ≥80）。 */
    public static final int PUBLISH_SCORE_GATE = 80;
    static final int SEVERITY_PROMPT = 1;
    static final int SEVERITY_WARNING = 2;
    static final int SEVERITY_BLOCKING = 3;
    private static final int SEVERITY_PROMPT_DEDUCTION = 5;
    private static final int SEVERITY_WARNING_DEDUCTION = 15;

    private final QcIssueMapper qcIssueMapper;
    private final QuestionMapper questionMapper;

    public QcIssueService(QcIssueMapper qcIssueMapper, QuestionMapper questionMapper) {
        this.qcIssueMapper = qcIssueMapper;
        this.questionMapper = questionMapper;
    }

    /** 机检警告落库（insert/update 通道共用；dry-run 不落）。 */
    public void createWarnings(Long questionId, Long batchId, List<QcVerdict.Warning> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            return;
        }
        for (QcVerdict.Warning warning : warnings) {
            QcIssue issue = new QcIssue();
            issue.setQuestionId(questionId);
            issue.setBatchId(batchId);
            issue.setRuleCode(warning.ruleCode());
            issue.setSeverity(SEVERITY_WARNING);
            issue.setDetail(warning.detailJson());
            issue.setStatus(0);
            qcIssueMapper.insert(issue);
        }
    }

    /** 批次级问题落库（R13：question_id=NULL、batch_id 非空，04 qc_issue 列语义）。 */
    public void createBatchWarning(Long batchId, QcVerdict.Warning warning) {
        QcIssue issue = new QcIssue();
        issue.setQuestionId(null);
        issue.setBatchId(batchId);
        issue.setRuleCode(warning.ruleCode());
        issue.setSeverity(SEVERITY_WARNING);
        issue.setDetail(warning.detailJson());
        issue.setStatus(0);
        qcIssueMapper.insert(issue);
    }

    /** 质检分与 qc_status 重算（写入路径完成/issue 处理后调用）。 */
    @Transactional
    public void recompute(long questionId) {
        Question question = questionMapper.selectById(questionId);
        if (question == null) {
            return;
        }
        List<QcIssue> pending = qcIssueMapper.selectList(new LambdaQueryWrapper<QcIssue>()
                .eq(QcIssue::getQuestionId, questionId)
                .eq(QcIssue::getStatus, 0));
        int score = 100;
        for (QcIssue issue : pending) {
            Integer severity = issue.getSeverity();
            if (severity != null && severity == SEVERITY_PROMPT) {
                score -= SEVERITY_PROMPT_DEDUCTION;
            } else if (severity != null && severity == SEVERITY_WARNING) {
                score -= SEVERITY_WARNING_DEDUCTION;
            }
        }
        question.setQualityScore(Math.max(0, score));
        question.setQcStatus(pending.isEmpty() ? 1 : 2);
        questionMapper.updateById(question);
    }

    /** B21 质检问题分页（severity/status/rule 过滤；默认待处理按严重度）。 */
    public PageVO<QcIssueVO> page(PageReq pageReq, Integer severity, Integer status, String rule) {
        LambdaQueryWrapper<QcIssue> wrapper = new LambdaQueryWrapper<>();
        if (severity != null) {
            wrapper.eq(QcIssue::getSeverity, severity);
        }
        if (status != null) {
            wrapper.eq(QcIssue::getStatus, status);
        } else {
            wrapper.orderByAsc(QcIssue::getStatus);
        }
        if (rule != null && !rule.isBlank()) {
            wrapper.eq(QcIssue::getRuleCode, rule);
        }
        wrapper.orderByDesc(QcIssue::getSeverity).orderByAsc(QcIssue::getId);
        Page<QcIssue> page = qcIssueMapper.selectPage(
                new Page<>(pageReq.getPage(), pageReq.getSize()), wrapper);
        List<QcIssueVO> list = page.getRecords().stream()
                .map(i -> new QcIssueVO(i.getId(), i.getQuestionId(), i.getRuleCode(), i.getSeverity(),
                        i.getDetail(), i.getStatus(), i.getCreatedAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /** B22 处理：{status:1|2} → 更新 + 质检分重算（B3104 不存在 / G0101 参数非法）。 */
    @Transactional
    public void handle(long id, QcHandleReq req, Long handlerId) {
        QcIssue issue = qcIssueMapper.selectById(id);
        if (issue == null) {
            throw new BizException(ErrorCode.B3104);
        }
        if (req.status() == null || (req.status() != 1 && req.status() != 2)) {
            throw new BizException(ErrorCode.G0101);
        }
        issue.setStatus(req.status());
        issue.setHandlerId(handlerId);
        issue.setHandledAt(LocalDateTime.now());
        qcIssueMapper.updateById(issue);
        if (issue.getQuestionId() != null) {
            recompute(issue.getQuestionId());
        }
    }

    /** 题目删除时清理关联质检问题（物理删，04 §2 删除策略）。 */
    @Transactional
    public void deleteByQuestion(long questionId) {
        qcIssueMapper.delete(new LambdaQueryWrapper<QcIssue>()
                .eq(QcIssue::getQuestionId, questionId));
    }

    /** 待处理阻断类问题计数（B33 blockingQc 统计位）。 */
    public long countBlockingPending() {
        return qcIssueMapper.selectCount(new LambdaQueryWrapper<QcIssue>()
                .eq(QcIssue::getSeverity, SEVERITY_BLOCKING)
                .eq(QcIssue::getStatus, 0));
    }

    /** 待处理问题计数（B33 pendingQc 统计位）。 */
    public long countPending() {
        return qcIssueMapper.selectCount(new LambdaQueryWrapper<QcIssue>()
                .eq(QcIssue::getStatus, 0));
    }
}
