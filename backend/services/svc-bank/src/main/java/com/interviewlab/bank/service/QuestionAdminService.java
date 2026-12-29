package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.bank.dto.FollowUpVO;
import com.interviewlab.bank.dto.QuestionAdminDetailVO;
import com.interviewlab.bank.dto.QuestionAdminVO;
import com.interviewlab.bank.dto.QuestionSaveReq;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.CollectionItem;
import com.interviewlab.bank.entity.KnowledgeNode;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.QuestionTag;
import com.interviewlab.bank.entity.RouteStageItem;
import com.interviewlab.bank.entity.Tag;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.CollectionItemMapper;
import com.interviewlab.bank.mapper.KnowledgeNodeMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.QuestionTagMapper;
import com.interviewlab.bank.mapper.RouteStageItemMapper;
import com.interviewlab.bank.service.qc.QcContext;
import com.interviewlab.bank.service.qc.QcRuleEngine;
import com.interviewlab.bank.service.qc.QcVerdict;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 管理端题目管理（05 §5.4.2 B12~B17）：
 *
 * <ul>
 *   <li>B14/B15 手工建题/编辑复用导入同一机检管线（07 §3.1「双入口键一致」）：
 *       阻断级 → 400 B1103（message 带 [Rxx] 规则号，单请求仅机检一次）；biz_key
 *       先查后插 + DuplicateKeyException 兜底 → 409 B4101（并发撞键与导入通道同码）；
 *       建题显式落草稿 status=2，qc 通过机检后走 B16 门禁上架；</li>
 *   <li>B16 状态流转：任意非上架态（2/0）→1 上架均须 qc_status=1 且 quality_score ≥80
 *       （07 §5 上架门禁；1→1 幂等重放放行）→ B1103；</li>
 *   <li>B17 物理删除：仅 status≠1 可删（上架中 → 409 B4104），关联（question_tag/
 *       route_stage_item/collection_item/qc_issue）随删（04 §2 删除策略）。</li>
 * </ul>
 */
@Service
public class QuestionAdminService {

    private static final Logger log = LoggerFactory.getLogger(QuestionAdminService.class);

    /** B16 参数合法状态枚举（2 草稿 1 上架 0 下架）。 */
    private static final Set<Integer> LEGAL_STATUS = Set.of(0, 1, 2);

    private final QuestionMapper questionMapper;
    private final QuestionTagMapper questionTagMapper;
    private final RouteStageItemMapper routeStageItemMapper;
    private final CollectionItemMapper collectionItemMapper;
    private final CategoryMapper categoryMapper;
    private final KnowledgeNodeMapper knowledgeNodeMapper;
    private final QuestionKeys questionKeys;
    private final TaxonomyService taxonomyService;
    private final QuestionContentService questionContentService;
    private final QcIssueService qcIssueService;
    private final QcRuleEngine qcRuleEngine;
    private final com.interviewlab.bank.config.BankServiceProperties properties;
    private final com.interviewlab.bank.integration.BankAuditReporter auditReporter;

    public QuestionAdminService(QuestionMapper questionMapper, QuestionTagMapper questionTagMapper,
                                RouteStageItemMapper routeStageItemMapper,
                                CollectionItemMapper collectionItemMapper,
                                CategoryMapper categoryMapper, KnowledgeNodeMapper knowledgeNodeMapper,
                                QuestionKeys questionKeys, TaxonomyService taxonomyService,
                                QuestionContentService questionContentService, QcIssueService qcIssueService,
                                QcRuleEngine qcRuleEngine, com.interviewlab.bank.config.BankServiceProperties properties,
                                com.interviewlab.bank.integration.BankAuditReporter auditReporter) {
        this.questionMapper = questionMapper;
        this.questionTagMapper = questionTagMapper;
        this.routeStageItemMapper = routeStageItemMapper;
        this.collectionItemMapper = collectionItemMapper;
        this.categoryMapper = categoryMapper;
        this.knowledgeNodeMapper = knowledgeNodeMapper;
        this.questionKeys = questionKeys;
        this.taxonomyService = taxonomyService;
        this.questionContentService = questionContentService;
        this.qcIssueService = qcIssueService;
        this.qcRuleEngine = qcRuleEngine;
        this.properties = properties;
        this.auditReporter = auditReporter;
    }

    // ==================== B12/B13 ====================

    /** B12 高密度题目列表（keyword/position/category/qStatus/qcStatus 过滤）。 */
    public PageVO<QuestionAdminVO> adminPage(PageReq pageReq, String keyword, String position,
                                             String category, Integer qStatus, Integer qcStatus) {
        LambdaQueryWrapper<Question> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            // LIKE 通配符转义（%/_/\），防止 keyword="%" 全表通配（MySQL 默认转义符为反斜杠）
            wrapper.like(Question::getTitle, escapeLike(keyword.trim()));
        }
        Long positionId = null;
        if (position != null && !position.isBlank()) {
            positionId = taxonomyService.requirePositionByCode(position).getId();
            wrapper.eq(Question::getPositionId, positionId);
        }
        if (category != null && !category.isBlank()) {
            // 组合查询按岗位限定 slug（uk_position_slug 岗位内唯一）：
            // 指定 position 时必须在该岗位树下解析，杜绝跨岗位同 slug 误配（rev N3）
            Category c = positionId != null
                    ? taxonomyService.resolveCategory(positionId, category)
                    : categoryMapper.selectOne(new LambdaQueryWrapper<Category>()
                            .eq(Category::getSlug, category)
                            .orderByAsc(Category::getId)
                            .last("LIMIT 1"));
            if (c == null) {
                return PageVO.empty(pageReq);
            }
            wrapper.eq(Question::getCategoryId, c.getId());
        }
        if (qStatus != null) {
            wrapper.eq(Question::getStatus, qStatus);
        }
        if (qcStatus != null) {
            wrapper.eq(Question::getQcStatus, qcStatus);
        }
        wrapper.orderByDesc(Question::getId);
        Page<Question> page = questionMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()), wrapper);
        if (page.getRecords().isEmpty()) {
            return PageVO.of(List.of(), page.getTotal(), pageReq);   // 空页免空集合 IN()
        }
        Map<Long, Category> categories = categoryMapper.selectBatchIds(
                        page.getRecords().stream().map(Question::getCategoryId).distinct().toList()).stream()
                .collect(Collectors.toMap(Category::getId, Function.identity()));
        List<Long> knowledgeIds = page.getRecords().stream()
                .map(Question::getKnowledgeId).filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, KnowledgeNode> knowledges = knowledgeIds.isEmpty() ? Map.of()
                : knowledgeNodeMapper.selectBatchIds(knowledgeIds).stream()
                        .collect(Collectors.toMap(KnowledgeNode::getId, Function.identity()));
        List<QuestionAdminVO> list = page.getRecords().stream().map(q -> {
            Category c = categories.get(q.getCategoryId());
            KnowledgeNode k = q.getKnowledgeId() == null ? null : knowledges.get(q.getKnowledgeId());
            return new QuestionAdminVO(q.getId(), q.getTitle(),
                    c != null ? c.getSlug() : null, k != null ? k.getSlug() : null,
                    q.getDifficulty(), q.getFrequency(), q.getQcStatus(), q.getStatus(),
                    q.getQualityScore(), q.getUpdatedAt());
        }).toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /** B13 全字段编辑视图（含草稿；B3101 不存在）。 */
    public QuestionAdminDetailVO adminDetail(long id) {
        Question q = requireQuestion(id);
        Position position = taxonomyService.requirePositionById(q.getPositionId());
        Category category = taxonomyService.requireCategoryById(q.getCategoryId());
        KnowledgeNode knowledge = q.getKnowledgeId() == null ? null : knowledgeNodeMapper.selectById(q.getKnowledgeId());
        List<FollowUpVO> followUps = JsonUtil.readFollowUps(q.getFollowUps()).stream()
                .map(m -> new FollowUpVO(m.get("question"), m.get("hint")))
                .toList();
        List<String> relatedSlugs = relatedSlugsOf(q);
        List<String> enterpriseTags = questionContentService.tagsOfQuestion(id).stream()
                .map(Tag::getName).toList();
        return new QuestionAdminDetailVO(q.getId(), position.getCode(), category.getSlug(),
                knowledge != null ? knowledge.getSlug() : null,
                q.getTitle(), q.getStem(), q.getQuickAnswer(), q.getDeepAnalysis(),
                q.getCaseStudy(), q.getCodeExample(), q.getPitfalls(),
                followUps, q.getVersionDiff(), relatedSlugs,
                q.getDifficulty(), q.getFrequency(), BriefAssembler.splitTags(q.getTags()), enterpriseTags,
                q.getQcStatus(), q.getQualityScore(), q.getStatus(), q.getViewCount(), q.getSortOrder(),
                q.getCreatedAt(), q.getUpdatedAt());
    }

    // ==================== B14/B15 ====================

    /** B14 手工建题：同一机检管线（B1103 阻断，单次机检），biz_key 撞键 B4101，落草稿 status=2。 */
    @Transactional
    public Long create(QuestionSaveReq req, UserPrincipal actor, String ip) {
        ParsedQuestion item = toParsed(req);
        Resolved resolved = resolveRefs(item);
        // 单请求单次机检（rev F6：结果确定性一致，杜绝 3 次全表标题重载）
        QcVerdict verdict = machineVerdict(item, resolved, null);
        if (verdict.blocked()) {
            throw new BizException(ErrorCode.B1103, verdict.blockings().get(0).message());
        }
        String bizKey = questionKeys.bizKey(item.position(), item.categorySlug(), item.title());
        Question existing = questionContentService.findByBizKey(bizKey);
        if (existing != null) {
            throw new BizException(ErrorCode.B4101);
        }

        Question entity = new Question();
        entity.setPositionId(resolved.position().getId());
        entity.setCategoryId(resolved.category().getId());
        entity.setBizKey(bizKey);
        entity.setStatus(2);            // 手工建题默认草稿，上架走 B16 门禁
        entity.setQcStatus(0);
        entity.setQualityScore(0);
        entity.setViewCount(0);
        entity.setSortOrder(req.sortOrder() == null ? 0 : req.sortOrder());
        entity.setCreatedBy(actor != null ? actor.userId() : null);
        entity.setUpdatedBy(actor != null ? actor.userId() : null);
        questionContentService.applyContent(entity, item, verdict.effectiveFrequency(),
                resolved.knowledge() != null ? resolved.knowledge().getId() : null, resolved.relatedIds());
        insertSafely(entity);

        Set<Long> touched = questionContentService.rebuildQuestionTags(
                entity.getId(), resolved.position().getId(), req.enterpriseTags());
        applyWarnings(entity.getId(), null, verdict.warnings());
        qcIssueService.recompute(entity.getId());
        questionContentService.refreshTagHotCounts(touched);
        auditReporter.reportAsync(actor, "QUESTION_CREATE", entity.getId(),
                Map.of("title", nvl(req.title()), "bizKey", bizKey), ip);
        log.info("[Admin] 建题 id={} bizKey={}", entity.getId(), bizKey);
        return entity.getId();
    }

    /** B15 编辑：内容全量覆盖，status/view_count 等库内字段保留；qc_status 重置重检（07 §3.3 同语义）。 */
    @Transactional
    public void update(long id, QuestionSaveReq req, UserPrincipal actor, String ip) {
        Question entity = requireQuestion(id);
        String originalDeepAnalysis = entity.getDeepAnalysis();   // R12 基准（applyContent 前捕获）
        ParsedQuestion item = toParsed(req);
        Resolved resolved = resolveRefs(item);
        QcVerdict verdict = machineVerdict(item, resolved, originalDeepAnalysis);   // 单次机检（含 R12）
        if (verdict.blocked()) {
            throw new BizException(ErrorCode.B1103, verdict.blockings().get(0).message());
        }
        String bizKey = questionKeys.bizKey(item.position(), item.categorySlug(), item.title());
        Question bizKeyOwner = questionContentService.findByBizKey(bizKey);
        if (bizKeyOwner != null && !bizKeyOwner.getId().equals(entity.getId())) {
            throw new BizException(ErrorCode.B4101);
        }

        // 编辑允许换挂岗位/分类（管理行为；导入通道换分类=新键旧题并存，二者语义不同）
        entity.setPositionId(resolved.position().getId());
        entity.setCategoryId(resolved.category().getId());
        entity.setBizKey(bizKey);
        entity.setUpdatedBy(actor != null ? actor.userId() : null);
        entity.setQcStatus(0);
        if (req.sortOrder() != null) {
            entity.setSortOrder(req.sortOrder());
        }
        questionContentService.applyContent(entity, item, verdict.effectiveFrequency(),
                resolved.knowledge() != null ? resolved.knowledge().getId() : null, resolved.relatedIds());
        updateSafely(entity);

        Set<Long> touched = questionContentService.rebuildQuestionTags(
                entity.getId(), resolved.position().getId(), req.enterpriseTags());
        applyWarnings(entity.getId(), null, verdict.warnings());
        qcIssueService.recompute(entity.getId());
        questionContentService.refreshTagHotCounts(touched);
        auditReporter.reportAsync(actor, "QUESTION_UPDATE", entity.getId(),
                Map.of("title", nvl(req.title())), ip);
    }

    // ==================== B16/B17 ====================

    /**
     * B16 状态流转（0/1/2；任意非上架态 →1 上架门禁 qc_status=1 且 quality_score≥80 → B1103）。
     * 门禁覆盖 2→1 与 0→1：质检不达标题「2→0 再 0→1」绕行同样被拦（rev S2 绕过路径封堵）；
     * 1→1 幂等重放不重复校验。
     */
    @Transactional
    public void updateStatus(long id, Integer status, UserPrincipal actor, String ip) {
        if (status == null || !LEGAL_STATUS.contains(status)) {
            throw new BizException(ErrorCode.G0101);
        }
        Question entity = requireQuestion(id);
        int previousStatus = entity.getStatus() == null ? -1 : entity.getStatus();
        if (status == 1 && previousStatus != 1) {
            // 上架门禁（07 §5 冻结）
            Integer qcStatus = entity.getQcStatus();
            Integer score = entity.getQualityScore();
            if (qcStatus == null || qcStatus != 1 || score == null || score < QcIssueService.PUBLISH_SCORE_GATE) {
                throw new BizException(ErrorCode.B1103);
            }
        }
        entity.setStatus(status);
        questionMapper.updateById(entity);
        auditReporter.reportAsync(actor, "QUESTION_STATUS", id,
                Map.of("from", previousStatus, "to", status), ip);
    }

    /** B17 物理删除：上架中（status=1）→ 409 B4104；关联随删（04 §2 删除策略）。 */
    @Transactional
    public void delete(long id, UserPrincipal actor, String ip) {
        Question entity = requireQuestion(id);
        if (entity.getStatus() != null && entity.getStatus() == 1) {
            throw new BizException(ErrorCode.B4104);
        }
        Set<Long> touchedTags = questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                        .eq(QuestionTag::getQuestionId, id)).stream()
                .map(QuestionTag::getTagId).collect(Collectors.toCollection(LinkedHashSet::new));
        questionTagMapper.delete(new LambdaQueryWrapper<QuestionTag>()
                .eq(QuestionTag::getQuestionId, id));
        // 路线/题单条目随删（rev F1：孤儿条目会使 B8/B10 计数与 B9/B11 渲染漂移、M3 进度悬空）
        routeStageItemMapper.delete(new LambdaQueryWrapper<RouteStageItem>()
                .eq(RouteStageItem::getQuestionId, id));
        collectionItemMapper.delete(new LambdaQueryWrapper<CollectionItem>()
                .eq(CollectionItem::getQuestionId, id));
        qcIssueService.deleteByQuestion(id);
        questionMapper.deleteById(id);
        questionContentService.refreshTagHotCounts(touchedTags);
        auditReporter.reportAsync(actor, "QUESTION_DELETE", id, Map.of("title", nvl(entity.getTitle())), ip);
    }

    // ==================== 解析与机检（与导入管线同口径） ====================

    private record Resolved(Position position, Category category, KnowledgeNode knowledge,
                            List<Long> relatedIds, List<String> missingRelated,
                            Set<String> missingEnterprise) {
    }

    /** 结构解析：岗位 B1101 / 分类 B1101 / 知识点·关联·企业标签 B3102 / 预留岗位 B1103。 */
    private Resolved resolveRefs(ParsedQuestion item) {
        Position position = taxonomyService.resolvePosition(item.position());
        if (position == null) {
            throw new BizException(ErrorCode.B1101);
        }
        if (position.getQuestionTarget() != null && position.getQuestionTarget() == 0) {
            // 预留岗位禁导题目（07 §4.3）——管理端同语义复用 B1103
            throw new BizException(ErrorCode.B1103, "[R10] 预留岗位（配额 0）禁止创建题目");
        }
        Category category = taxonomyService.resolveCategory(position.getId(), item.categorySlug());
        if (category == null) {
            throw new BizException(ErrorCode.B1101);
        }
        KnowledgeNode knowledge = null;
        if (item.knowledgeSlug() != null) {
            knowledge = taxonomyService.resolveKnowledge(position.getId(), item.knowledgeSlug());
            if (knowledge == null) {
                throw new BizException(ErrorCode.B3102);
            }
        }
        List<String> missingRelated = new ArrayList<>();
        if (item.relatedKnowledge() != null) {
            Set<String> knownSlugs = taxonomyService.knowledgeNodesOfPosition(position.getId()).stream()
                    .map(KnowledgeNode::getSlug).collect(Collectors.toSet());
            for (String slug : item.relatedKnowledge()) {
                if (!knownSlugs.contains(slug)) {
                    missingRelated.add(slug);
                }
            }
            if (!missingRelated.isEmpty()) {
                throw new BizException(ErrorCode.B3102,
                        "relatedKnowledge 不存在于同岗位知识树: " + String.join(",", missingRelated));
            }
        }
        Set<String> missingEnterprise = new LinkedHashSet<>();
        if (item.enterpriseTags() != null) {
            for (String name : item.enterpriseTags()) {
                if (taxonomyService.resolveEnterpriseTag(position.getId(), name) == null) {
                    missingEnterprise.add(name);
                }
            }
            if (!missingEnterprise.isEmpty()) {
                throw new BizException(ErrorCode.B3102,
                        "企业标签不存在（type=enterprise 同岗位）: " + String.join(",", missingEnterprise));
            }
        }
        List<Long> relatedIds = new ArrayList<>();
        if (item.relatedKnowledge() != null && !item.relatedKnowledge().isEmpty()) {
            Map<String, Long> slugToId = taxonomyService.knowledgeNodesOfPosition(position.getId()).stream()
                    .collect(Collectors.toMap(KnowledgeNode::getSlug, KnowledgeNode::getId, (a, b) -> a));
            for (String slug : item.relatedKnowledge()) {
                Long kid = slugToId.get(slug);
                if (kid != null) {
                    relatedIds.add(kid);
                }
            }
        }
        return new Resolved(position, category, knowledge, relatedIds, missingRelated, missingEnterprise);
    }

    /** 机检判定（单请求仅执行一次；update 通道传既有 deepAnalysis 供 R12）。 */
    private QcVerdict machineVerdict(ParsedQuestion item, Resolved resolved, String existingDeepAnalysis) {
        Set<String> whitelist = new HashSet<>(properties.getQc().getHighfreqWhitelist()
                .getOrDefault(resolved.position().getCode(), List.of()));
        Set<String> titles = questionMapper.selectList(new QueryWrapper<Question>()
                        .select("title")
                        .eq("position_id", resolved.position().getId())).stream()
                .map(q -> TitleNormalizer.normalize(q.getTitle()))
                .collect(Collectors.toSet());
        QcContext context = new QcContext(item.position(), true,
                resolved.position().getQuestionTarget(), true,
                resolved.knowledge() != null || item.knowledgeSlug() == null,
                resolved.missingRelated(), resolved.missingEnterprise(),
                whitelist, titles, existingDeepAnalysis);
        return qcRuleEngine.check(item, context);
    }

    private void applyWarnings(long questionId, Long batchId, List<QcVerdict.Warning> warnings) {
        qcIssueService.createWarnings(questionId, batchId, warnings);
    }

    /** 先查后插仍可能并发撞 uk_biz_key：DuplicateKeyException 兜底映射 B4101（05 B14，03 §3.4）。 */
    private void insertSafely(Question entity) {
        try {
            questionMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.B4101);
        }
    }

    private void updateSafely(Question entity) {
        try {
            questionMapper.updateById(entity);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.B4101);
        }
    }

    /** LIKE 通配符转义（MySQL 默认转义符为反斜杠）。 */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // ==================== 装配 ====================

    private Question requireQuestion(long id) {
        Question question = questionMapper.selectById(id);
        if (question == null) {
            throw new BizException(ErrorCode.B3101);
        }
        return question;
    }

    private List<String> relatedSlugsOf(Question q) {
        List<Long> ids = JsonUtil.readLongArray(q.getRelatedIds());
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, KnowledgeNode> nodes = taxonomyService.knowledgeNodesOfPosition(q.getPositionId()).stream()
                .collect(Collectors.toMap(KnowledgeNode::getId, Function.identity()));
        return ids.stream()
                .map(nodes::get)
                .filter(java.util.Objects::nonNull)
                .map(KnowledgeNode::getSlug)
                .toList();
    }

    private static ParsedQuestion toParsed(QuestionSaveReq req) {
        List<ParsedQuestion.FollowUp> followUps = req.followUps() == null ? null
                : req.followUps().stream()
                .map(fu -> new ParsedQuestion.FollowUp(fu.question(), fu.hint()))
                .toList();
        return new ParsedQuestion(0, req.position(), req.categorySlug(), req.knowledgeSlug(),
                req.title(), req.stem(), req.quickAnswer(), req.deepAnalysis(), req.caseStudy(),
                req.codeExample(), req.pitfalls(), followUps, req.versionDiff(),
                req.relatedKnowledge(), req.difficulty(), req.frequency(), req.tags(),
                req.enterpriseTags());
    }

    private static String nvl(String s) {
        return s != null ? s : "";
    }
}
