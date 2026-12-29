package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.bank.config.BankServiceProperties;
import com.interviewlab.bank.dto.ImportBatchDetailVO;
import com.interviewlab.bank.dto.ImportBatchVO;
import com.interviewlab.bank.dto.ImportErrorItem;
import com.interviewlab.bank.dto.ImportResultVO;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.ImportBatch;
import com.interviewlab.bank.entity.KnowledgeNode;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.Tag;
import com.interviewlab.bank.mapper.ImportBatchMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * v2 格式批量导入（05 §5.4.2 B18~B20，07 §2~§5 冻结管线）：
 *
 * <ol>
 *   <li>并发互斥：Redis SETNX 跨实例锁（{@link ImportBatchLock}）——第二请求快速
 *       拒绝 → 409 B4102（05 B18）；锁在事务外获取、事务终结后释放，覆盖提交与回滚；
 *       status=0 残留检查兜底 Redis TTL 过期后的崩溃残留；</li>
 *   <li>文件级前置校验 F1~F5（07 §3.4）：F1 JSON 解析 G0102 / F2 schemaVersion 与文件头
 *       结构 B1103 / F3 超题量上限 B1103 / F5 空数组 B1103——整文件拒绝仅记 errors[]（line=0），
 *       <b>不计入题目 total_count</b>（07 §3.4 F1 口径）；</li>
 *   <li>条目级管线：F4 文件头一致性（B1101，条目级计错）→ 绑定（R04 未声明字段拒绝）→
 *       biz_key 批内重复（B4101）→ skip 短路（content_hash 相同零写入零 issue）→
 *       机检 R01~R14 → upsert 三态（R06：insert/update/skip，修复 1.0 D4）；
 *       并发撞 uk_biz_key 的 DuplicateKeyException 兜底映射 B4101（逐条错误隔离，
 *       与 B14/B15 手工入口同码，03 §3.4 注册值）；</li>
 *   <li>dry-run：全流程校验、统计与错误报告照常，零业务写入，仅落一条
 *       dry_run=1 审计行（07 §3.4）；</li>
 *   <li>批次收尾：R13 分布校验批次级 qc_issue、质检分重算、tag hot_count 重算、
 *       error_report JSON 落库（逐条入库，不做文件级回滚）。</li>
 * </ol>
 */
@Service
public class ImportService {

    private static final Logger log = LoggerFactory.getLogger(ImportService.class);

    /** 07 §2 Schema 条目允许键（additionalProperties=false）。 */
    private static final Set<String> ITEM_ALLOWED_KEYS = Set.of(
            "position", "categorySlug", "knowledgeSlug", "title", "stem", "quickAnswer", "deepAnalysis",
            "caseStudy", "codeExample", "pitfalls", "followUps", "versionDiff", "relatedKnowledge",
            "difficulty", "frequency", "tags", "enterpriseTags");

    private final ImportBatchMapper importBatchMapper;
    private final QuestionMapper questionMapper;
    private final QuestionKeys questionKeys;
    private final TaxonomyService taxonomyService;
    private final QuestionContentService questionContentService;
    private final QcIssueService qcIssueService;
    private final QcRuleEngine qcRuleEngine;
    private final BankServiceProperties properties;
    private final ImportBatchLock importBatchLock;
    private final ObjectProvider<PlatformTransactionManager> txManagerProvider;
    /** 懒构建（离线切片无事务管理器 bean，仅首次导入时解析）。 */
    private volatile TransactionTemplate transactionTemplate;

    public ImportService(ImportBatchMapper importBatchMapper, QuestionMapper questionMapper,
                         QuestionKeys questionKeys, TaxonomyService taxonomyService,
                         QuestionContentService questionContentService, QcIssueService qcIssueService,
                         QcRuleEngine qcRuleEngine, BankServiceProperties properties,
                         ImportBatchLock importBatchLock,
                         ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.importBatchMapper = importBatchMapper;
        this.questionMapper = questionMapper;
        this.questionKeys = questionKeys;
        this.taxonomyService = taxonomyService;
        this.questionContentService = questionContentService;
        this.qcIssueService = qcIssueService;
        this.qcRuleEngine = qcRuleEngine;
        this.properties = properties;
        this.importBatchLock = importBatchLock;
        this.txManagerProvider = txManagerProvider;
    }

    private TransactionTemplate txTemplate() {
        TransactionTemplate template = transactionTemplate;
        if (template == null) {
            synchronized (this) {
                template = transactionTemplate;
                if (template == null) {
                    template = new TransactionTemplate(txManagerProvider.getObject());
                    transactionTemplate = template;
                }
            }
        }
        return template;
    }

    // ==================== B18 导入入口 ====================

    /**
     * 批量导入（多文件同批；错误隔离：单条/单文件失败不影响其余）。
     *
     * <p>互斥时序：锁获取在事务开启之前、释放在 {@code finally}——
     * {@code TransactionTemplate.execute} 返回即事务已 commit/rollback，
     * 保证「解锁绝不先于事务终结」（07 §3.4 冻结语义；失败后锁即时可复得）。</p>
     */
    public ImportResultVO importFiles(List<MultipartFile> files, boolean dryRun, UserPrincipal actor) {
        String lockToken = importBatchLock.acquire();
        if (lockToken == null) {
            // 并发互斥（07 §3.4）：已有处理中批次 → 409 B4102（快速拒绝）
            throw new BizException(ErrorCode.B4102);
        }
        try {
            return txTemplate().execute(status -> {
                ImportResultVO result = doImport(files, dryRun, actor, lockToken);
                requireLease(lockToken);
                return result;
            });
        } finally {
            try {
                importBatchLock.release(lockToken);
            } catch (RuntimeException ex) {
                // 数据库事务已经结束，释放失败不能覆盖提交结果或原始异常。
                log.warn("[Import] 释放锁失败，等待租约过期，异常类型={}", ex.getClass().getSimpleName());
            }
        }
    }

    private void requireLease(String token) {
        if (!importBatchLock.renew(token)) {
            throw new BizException(ErrorCode.B4102);
        }
    }

    private ImportResultVO doImport(List<MultipartFile> files, boolean dryRun, UserPrincipal actor,
                                    String lockToken) {
        // 兜底：Redis TTL 过期窗口内的崩溃残留 status=0 批次（提交行对后续事务可见）
        long processing = importBatchMapper.selectCount(new LambdaQueryWrapper<ImportBatch>()
                .eq(ImportBatch::getStatus, 0));
        if (processing > 0) {
            throw new BizException(ErrorCode.B4102);
        }
        ImportBatch batch = new ImportBatch();
        batch.setFileName(collectFileNames(files));
        batch.setFileMd5(collectMd5(files));
        batch.setTotalCount(0);
        batch.setInsertCount(0);
        batch.setUpdateCount(0);
        batch.setSkipCount(0);
        batch.setErrorCount(0);
        batch.setDryRun(dryRun ? 1 : 0);
        batch.setStatus(0);
        batch.setOperatorId(actor != null ? actor.userId() : null);
        importBatchMapper.insert(batch);

        BatchState state = new BatchState();
        for (MultipartFile file : files) {
            requireLease(lockToken);
            processFile(file, batch, dryRun, actor, state);
        }

        // 收尾：R13 批次分布校验 + 警告/质检分/hot_count（dry-run 零业务写入）
        if (!dryRun) {
            for (QcVerdict.Warning warning : qcRuleEngine.checkBatchDistribution(
                    state.categoryTargets, state.categoryCounts, state.processedCount, state.highFreqCount)) {
                qcIssueService.createBatchWarning(batch.getId(), warning);
            }
            for (PendingWarnings pending : state.pendingWarnings) {
                qcIssueService.createWarnings(pending.questionId(), batch.getId(), pending.warnings());
                qcIssueService.recompute(pending.questionId());
            }
            questionContentService.refreshTagHotCounts(state.touchedTagIds);
        }

        // 批次落账（07 §3.4）：total_count = insert+update+skip+error（条目级口径）；
        // 文件级拒绝（F1/F2/F3/F5）仅记 errors[]（line=0），不参与 total/errorCount
        batch.setPositionCode(state.firstPositionCode);
        batch.setTotalCount(state.insertCount + state.updateCount + state.skipCount + state.errorCount);
        batch.setInsertCount(state.insertCount);
        batch.setUpdateCount(state.updateCount);
        batch.setSkipCount(state.skipCount);
        batch.setErrorCount(state.errorCount);
        batch.setErrorReport(JsonUtil.write(state.errors));
        batch.setStatus(1);
        batch.setFinishedAt(LocalDateTime.now());
        importBatchMapper.updateById(batch);
        log.info("[Import] 批次待提交 batchId={} dryRun={} files={} insert={} update={} skip={} error={}",
                batch.getId(), dryRun, files.size(), state.insertCount, state.updateCount,
                state.skipCount, state.errorCount);
        return new ImportResultVO(batch.getId(), files.size(), state.insertCount,
                state.updateCount, state.skipCount, state.errors);
    }

    // ==================== 文件级处理（F1~F3/F5） ====================

    private void processFile(MultipartFile file, ImportBatch batch, boolean dryRun,
                             UserPrincipal actor, BatchState state) {
        String fileName = file.getOriginalFilename() == null ? "upload.json" : file.getOriginalFilename();
        JsonNode root;
        try {
            String text = new String(file.getBytes(), StandardCharsets.UTF_8);
            if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
                text = text.substring(1);   // UTF-8 BOM 容错剥离（07 §2.1 无 BOM 约定）
            }
            root = JsonUtil.MAPPER.readTree(text);
        } catch (Exception e) {
            // F1：JSON 解析失败——errors[] 记一条（line=0），不计入题目 total_count（07 §3.4）
            state.errors.add(new ImportErrorItem(0, "G0102", fileName + " JSON 解析失败"));
            return;
        }
        // F2/F5：schemaVersion 恒 2.0 + 文件头结构 + questions 非空数组
        JsonNode schemaVersion = root.path("schemaVersion");
        JsonNode headerPosition = root.path("position");
        JsonNode headerCategory = root.path("categorySlug");
        JsonNode questions = root.path("questions");
        if (!schemaVersion.isTextual() || !"2.0".equals(schemaVersion.asText())
                || !headerPosition.isTextual() || !headerCategory.isTextual()
                || !questions.isArray() || questions.isEmpty()) {
            // F2/F5：整文件拒绝——errors[] 记一条（line=0），不计入题目 total_count（07 §3.4）
            state.errors.add(new ImportErrorItem(0, "B1103",
                    fileName + " 文件包结构不合规（schemaVersion/文件头/questions）"));
            return;
        }
        // F3：单文件题量上限（import.max-questions-per-file，默认 100）——同文件级拒绝口径
        if (questions.size() > properties.getImportCfg().getMaxQuestionsPerFile()) {
            state.errors.add(new ImportErrorItem(0, "B1103",
                    fileName + " 单文件题数超上限 " + properties.getImportCfg().getMaxQuestionsPerFile()));
            return;
        }
        String headerPos = headerPosition.asText();
        String headerCat = headerCategory.asText();
        if (state.firstPositionCode == null) {
            state.firstPositionCode = headerPos;
        }
        for (int i = 0; i < questions.size(); i++) {
            processItem(questions.get(i), i + 1, headerPos, headerCat, dryRun, actor, state);
        }
    }

    // ==================== 条目级管线（F4 → 绑定 → R06 三态 → 机检 → 落库） ====================

    private void processItem(JsonNode itemNode, int line, String headerPos, String headerCat,
                             boolean dryRun, UserPrincipal actor, BatchState state) {
        // F4：条目 position/categorySlug 必须与文件头相等
        JsonNode positionNode = itemNode.path("position");
        JsonNode categoryNode = itemNode.path("categorySlug");
        if (!positionNode.isTextual() || !headerPos.equals(positionNode.asText())
                || !categoryNode.isTextual() || !headerCat.equals(categoryNode.asText())) {
            state.errors.add(new ImportErrorItem(line, "B1101", "条目 position/categorySlug 与文件头不一致"));
            state.errorCount++;
            return;
        }
        // 条目绑定（additionalProperties=false → R04 拒绝）
        BindResult bound = bindItem(itemNode, line, headerPos, headerCat);
        if (bound.error() != null) {
            state.errors.add(new ImportErrorItem(line, "B1103", bound.error()));
            state.errorCount++;
            return;
        }
        ParsedQuestion item = bound.question();

        // 结构解析（岗位/分类/知识点/关联/企业标签）
        Position position = taxonomyService.resolvePosition(item.position());
        Category category = position == null ? null
                : taxonomyService.resolveCategory(position.getId(), item.categorySlug());
        KnowledgeNode knowledge = position == null || item.knowledgeSlug() == null ? null
                : taxonomyService.resolveKnowledge(position.getId(), item.knowledgeSlug());
        List<String> missingRelated = new ArrayList<>();
        if (position != null && item.relatedKnowledge() != null) {
            Set<String> knownSlugs = taxonomyService.knowledgeNodesOfPosition(position.getId()).stream()
                    .map(KnowledgeNode::getSlug).collect(Collectors.toSet());
            for (String slug : item.relatedKnowledge()) {
                if (!knownSlugs.contains(slug)) {
                    missingRelated.add(slug);
                }
            }
        }
        Set<String> missingEnterprise = new LinkedHashSet<>();
        if (position != null && item.enterpriseTags() != null) {
            for (String name : item.enterpriseTags()) {
                if (taxonomyService.resolveEnterpriseTag(position.getId(), name) == null) {
                    missingEnterprise.add(name);
                }
            }
        }
        Set<String> whitelist = position == null ? Set.of()
                : new HashSet<>(properties.getQc().getHighfreqWhitelist()
                .getOrDefault(position.getCode(), List.of()));

        // R06：biz_key 三态判定前置（批内重复 / skip 短路 / update 通道 R12 上下文）
        String bizKey = questionKeys.bizKey(item.position(), item.categorySlug(), item.title());
        Integer priorLine = state.inBatchKeys.putIfAbsent(bizKey, line);
        if (priorLine != null) {
            state.errors.add(new ImportErrorItem(line, "B4101",
                    "批内重复（与第 " + priorLine + " 条同 biz_key，先到先得）"));
            state.errorCount++;
            return;
        }
        Question existing = questionContentService.findByBizKey(bizKey);
        if (existing != null) {
            String storedHash = storedContentHash(existing);
            if (storedHash != null && storedHash.equals(questionKeys.contentHash(item))) {
                // skip：内容无变化 → 零写入零 issue（07 §3.3）；R09 基准已含该题既有标题
                state.skipCount++;
                state.processedCount++;
                return;
            }
        }

        // 机检（单次判定；update 通道携带既有 deepAnalysis 供 R12）
        Set<String> titleBaselines = state.titlesByPosition
                .computeIfAbsent(item.position(), this::loadNormalizedTitles);
        QcContext context = new QcContext(item.position(), position != null,
                position != null ? position.getQuestionTarget() : null,
                category != null, knowledge != null, missingRelated, missingEnterprise,
                whitelist, titleBaselines, existing != null ? existing.getDeepAnalysis() : null);
        QcVerdict verdict = qcRuleEngine.check(item, context);
        if (verdict.blocked()) {
            QcVerdict.Blocking blocking = verdict.blockings().get(0);
            state.errors.add(new ImportErrorItem(line, blocking.errorCode(), blocking.message()));
            state.errorCount++;
            return;
        }

        // dry-run：校验与统计已产出，到此为止（零业务写入）
        if (dryRun) {
            if (existing == null) {
                state.insertCount++;
            } else {
                state.updateCount++;
            }
            state.processedCount++;
            if (category != null) {
                state.categoryCounts.merge(category.getId(), 1, Integer::sum);
                if (category.getQuestionTarget() != null) {
                    state.categoryTargets.putIfAbsent(category.getId(), category.getQuestionTarget());
                }
            }
            if (verdict.effectiveFrequency() == 1) {
                state.highFreqCount++;
            }
            return;
        }

        // upsert 写入（错误隔离：被上方阻断的条目不会走到这里）
        List<Long> relatedIds = resolveRelatedIds(item, position);
        Question entity;
        if (existing == null) {
            entity = new Question();
            entity.setPositionId(position.getId());
            entity.setCategoryId(category.getId());
            entity.setBizKey(bizKey);
            entity.setStatus(2);            // 导入显式草稿（07 §3.3，不依赖 DDL 列默认）
            entity.setQcStatus(0);
            entity.setQualityScore(0);
            entity.setViewCount(0);
            entity.setSortOrder(0);
            entity.setCreatedBy(actor != null ? actor.userId() : null);
            entity.setUpdatedBy(actor != null ? actor.userId() : null);
            questionContentService.applyContent(entity, item, verdict.effectiveFrequency(),
                    knowledge != null ? knowledge.getId() : null, relatedIds);
            if (upsertConflicted(() -> questionMapper.insert(entity))) {
                // 并发撞 uk_biz_key（如与 B14 手工建题同窗口）→ B4101 逐条隔离（03 §3.4）
                state.errors.add(new ImportErrorItem(line, "B4101",
                        "批外并发唯一键冲突（uk_biz_key 已被其他请求写入）"));
                state.errorCount++;
                return;
            }
            state.insertCount++;
        } else {
            entity = existing;
            // update 保留清单（07 §3.3 冻结）：id/position_id/category_id（键语义不变）/
            // view_count/sort_order/status/created_by/created_at；qc_status 重置重检
            entity.setUpdatedBy(actor != null ? actor.userId() : null);
            entity.setQcStatus(0);
            questionContentService.applyContent(entity, item, verdict.effectiveFrequency(),
                    knowledge != null ? knowledge.getId() : null, relatedIds);
            if (upsertConflicted(() -> questionMapper.updateById(entity))) {
                state.errors.add(new ImportErrorItem(line, "B4101",
                        "批外并发唯一键冲突（uk_biz_key 已被其他请求写入）"));
                state.errorCount++;
                return;
            }
            state.updateCount++;
        }
        Set<Long> touchedTags = questionContentService.rebuildQuestionTags(
                entity.getId(), position.getId(), item.enterpriseTags());
        state.touchedTagIds.addAll(touchedTags);
        state.pendingWarnings.add(new PendingWarnings(entity.getId(), verdict.warnings()));
        if (category != null) {
            state.categoryCounts.merge(category.getId(), 1, Integer::sum);
            if (category.getQuestionTarget() != null) {
                state.categoryTargets.putIfAbsent(category.getId(), category.getQuestionTarget());
            }
        }
        if (verdict.effectiveFrequency() == 1) {
            state.highFreqCount++;
        }
        state.processedCount++;
        titleBaselines.add(item.normalizedTitle());
    }

    // ==================== 条目绑定（Schema additionalProperties=false） ====================

    /** 并发撞唯一键兜底（MySQL 单条语句失败不中断事务，逐条错误隔离保持）。 */
    private static boolean upsertConflicted(java.util.function.Supplier<Integer> write) {
        try {
            write.get();
            return false;
        } catch (org.springframework.dao.DuplicateKeyException e) {
            return true;
        }
    }

    private record BindResult(ParsedQuestion question, String error) {
    }

    private BindResult bindItem(JsonNode node, int line, String position, String categorySlug) {
        List<String> unknown = new ArrayList<>();
        Iterator<String> fieldNames = node.fieldNames();
        while (fieldNames.hasNext()) {
            String name = fieldNames.next();
            if (!ITEM_ALLOWED_KEYS.contains(name)) {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            return new BindResult(null,
                    "[R04] 未声明字段（additionalProperties=false）: " + String.join(",", unknown));
        }
        List<ParsedQuestion.FollowUp> followUps = null;
        JsonNode followUpsNode = node.path("followUps");
        if (!followUpsNode.isMissingNode() && !followUpsNode.isNull()) {
            if (!followUpsNode.isArray()) {
                return new BindResult(null, "[R04] followUps 须为数组");
            }
            followUps = new ArrayList<>();
            for (JsonNode fu : followUpsNode) {
                JsonNode questionNode = fu.path("question");
                if (!questionNode.isTextual()) {
                    return new BindResult(null, "[R04] followUps[].question 必填");
                }
                List<String> fuUnknown = new ArrayList<>();
                Iterator<String> fuFields = fu.fieldNames();
                while (fuFields.hasNext()) {
                    String key = fuFields.next();
                    if (!key.equals("question") && !key.equals("hint")) {
                        fuUnknown.add(key);
                    }
                }
                if (!fuUnknown.isEmpty()) {
                    return new BindResult(null, "[R04] followUps[] 未声明字段: " + String.join(",", fuUnknown));
                }
                JsonNode hintNode = fu.path("hint");
                followUps.add(new ParsedQuestion.FollowUp(questionNode.asText(),
                        hintNode.isTextual() ? hintNode.asText() : null));
            }
        }
        return new BindResult(new ParsedQuestion(
                line,
                position,
                categorySlug,
                textOrNull(node, "knowledgeSlug"),
                textOrNull(node, "title"),
                textOrNull(node, "stem"),
                textOrNull(node, "quickAnswer"),
                textOrNull(node, "deepAnalysis"),
                textOrNull(node, "caseStudy"),
                textOrNull(node, "codeExample"),
                textOrNull(node, "pitfalls"),
                followUps,
                textOrNull(node, "versionDiff"),
                stringList(node, "relatedKnowledge"),
                intOrNull(node, "difficulty"),
                intOrNull(node, "frequency"),
                stringList(node, "tags"),
                stringList(node, "enterpriseTags")), null);
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : null;
    }

    private static Integer intOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isInt() ? value.asInt() : null;
    }

    private static List<String> stringList(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray() || value.isEmpty()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        value.forEach(v -> out.add(v.isTextual() ? v.asText() : null));
        return out;
    }

    // ==================== 既有题内容哈希（存储行重建，07 §3.2 同口径） ====================

    /**
     * 存储行 content_hash 重算：9 维从列还原、related_ids 经知识点解析回 slug、
     * tags 逗号拆分、enterpriseTags 经 question_tag 还原名称——与入参与同一 canonicalJSON。
     * 历史行（related slug 被删等）解析失败 → null（判为内容变更走 update，保守正确）。
     */
    private String storedContentHash(Question existing) {
        List<ParsedQuestion.FollowUp> followUps = JsonUtil.readFollowUps(existing.getFollowUps()).stream()
                .map(m -> new ParsedQuestion.FollowUp(m.get("question"), m.get("hint")))
                .toList();
        List<Long> relatedIds = JsonUtil.readLongArray(existing.getRelatedIds());
        List<String> relatedSlugs = new ArrayList<>();
        if (!relatedIds.isEmpty()) {
            Map<Long, String> idToSlug = taxonomyService.knowledgeNodesOfPosition(existing.getPositionId())
                    .stream().collect(Collectors.toMap(KnowledgeNode::getId, KnowledgeNode::getSlug));
            for (Long id : relatedIds) {
                String slug = idToSlug.get(id);
                if (slug == null) {
                    return null;
                }
                relatedSlugs.add(slug);
            }
        }
        List<String> enterpriseNames = new ArrayList<>();
        List<Tag> storedTags = questionContentService.tagsOfQuestion(existing.getId());
        if (storedTags != null) {
            for (Tag tag : storedTags) {
                enterpriseNames.add(tag.getName());
            }
        }
        // knowledgeSlug 参与 content_hash（07 §3.2）：存储行为 knowledge_id，重建为 slug
        String storedKnowledgeSlug = null;
        if (existing.getKnowledgeId() != null) {
            Map<Long, KnowledgeNode> idToNode = taxonomyService.knowledgeNodesOfPosition(
                    existing.getPositionId()).stream()
                    .collect(Collectors.toMap(KnowledgeNode::getId, n -> n));
            KnowledgeNode node = idToNode.get(existing.getKnowledgeId());
            storedKnowledgeSlug = node != null ? node.getSlug() : null;
        }
        ParsedQuestion stored = new ParsedQuestion(0, null, null, storedKnowledgeSlug,
                existing.getTitle(),
                existing.getStem(), existing.getQuickAnswer(), existing.getDeepAnalysis(),
                existing.getCaseStudy(), existing.getCodeExample(), existing.getPitfalls(),
                followUps, existing.getVersionDiff(), relatedSlugs,
                existing.getDifficulty(), existing.getFrequency(),
                BriefAssembler.splitTags(existing.getTags()), enterpriseNames);
        return questionKeys.contentHash(stored);
    }

    private List<Long> resolveRelatedIds(ParsedQuestion item, Position position) {
        if (item.relatedKnowledge() == null || item.relatedKnowledge().isEmpty()) {
            return List.of();
        }
        Map<String, Long> slugToId = taxonomyService.knowledgeNodesOfPosition(position.getId()).stream()
                .collect(Collectors.toMap(KnowledgeNode::getSlug, KnowledgeNode::getId,
                        (a, b) -> a, LinkedHashMap::new));
        List<Long> ids = new ArrayList<>();
        for (String slug : item.relatedKnowledge()) {
            Long id = slugToId.get(slug);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** 同岗位既有题归一化标题集（R09 相似度比对基准；按 position 缓存于批次内）。 */
    private Set<String> loadNormalizedTitles(String positionCode) {
        Position position = taxonomyService.resolvePosition(positionCode);
        if (position == null) {
            return new HashSet<>();
        }
        List<Question> titles = questionMapper.selectList(new QueryWrapper<Question>()
                .select("title")
                .eq("position_id", position.getId()));
        Set<String> out = new HashSet<>(titles.size() * 2);
        for (Question q : titles) {
            out.add(TitleNormalizer.normalize(q.getTitle()));
        }
        return out;
    }

    /** 批内可变状态（单请求生命周期）。 */
    private static class BatchState {
        final List<ImportErrorItem> errors = new ArrayList<>();
        final Map<String, Integer> inBatchKeys = new HashMap<>();
        final Map<String, Set<String>> titlesByPosition = new HashMap<>();
        final List<PendingWarnings> pendingWarnings = new ArrayList<>();
        final Set<Long> touchedTagIds = new LinkedHashSet<>();
        final Map<Long, Integer> categoryCounts = new LinkedHashMap<>();
        final Map<Long, Integer> categoryTargets = new LinkedHashMap<>();
        int insertCount;
        int updateCount;
        int skipCount;
        int errorCount;
        long processedCount;
        long highFreqCount;
        String firstPositionCode;
    }

    private record PendingWarnings(Long questionId, List<QcVerdict.Warning> warnings) {
    }

    // ==================== B19/B20 批次查询 ====================

    public PageVO<ImportBatchVO> batchPage(PageReq pageReq) {
        Page<ImportBatch> page = importBatchMapper.selectPage(
                new Page<>(pageReq.getPage(), pageReq.getSize()),
                new LambdaQueryWrapper<ImportBatch>().orderByDesc(ImportBatch::getId));
        List<ImportBatchVO> list = page.getRecords().stream().map(ImportService::toBatchVO).toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    public ImportBatchDetailVO batchDetail(long id) {
        ImportBatch batch = importBatchMapper.selectById(id);
        if (batch == null) {
            throw new BizException(ErrorCode.B3104);
        }
        List<ImportErrorItem> errorReport = new ArrayList<>();
        if (batch.getErrorReport() != null && !batch.getErrorReport().isBlank()) {
            try {
                errorReport = List.of(JsonUtil.MAPPER.readValue(batch.getErrorReport(),
                        ImportErrorItem[].class));
            } catch (Exception e) {
                log.warn("[Import] 批次 {} error_report 解析失败", id);
            }
        }
        ImportBatchVO base = toBatchVO(batch);
        return new ImportBatchDetailVO(base.id(), base.fileName(), base.positionCode(),
                base.totalCount(), base.insertCount(), base.updateCount(), base.skipCount(),
                base.errorCount(), base.dryRun(), base.status(), base.createdAt(), errorReport);
    }

    private static ImportBatchVO toBatchVO(ImportBatch batch) {
        return new ImportBatchVO(batch.getId(), batch.getFileName(), batch.getPositionCode(),
                batch.getTotalCount() == null ? 0 : batch.getTotalCount(),
                batch.getInsertCount() == null ? 0 : batch.getInsertCount(),
                batch.getUpdateCount() == null ? 0 : batch.getUpdateCount(),
                batch.getSkipCount() == null ? 0 : batch.getSkipCount(),
                batch.getErrorCount() == null ? 0 : batch.getErrorCount(),
                batch.getDryRun() != null && batch.getDryRun() == 1,
                batch.getStatus(), batch.getCreatedAt());
    }

    // ==================== 工具 ====================

    /** 批次展示用文件名（file_name VARCHAR(200)：多文件拼接超长时截断，仅展示位）。 */
    private static String collectFileNames(List<MultipartFile> files) {
        String joined = files.stream()
                .map(f -> f.getOriginalFilename() == null ? "upload" : f.getOriginalFilename())
                .reduce((a, b) -> a + "," + b)
                .orElse("-");
        return joined.length() <= 200 ? joined : joined.substring(0, 200);
    }

    /** 批次展示用文件指纹（07 §2.1：不用于去重）。 */
    private static String collectMd5(List<MultipartFile> files) {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            for (MultipartFile file : files) {
                String name = file.getOriginalFilename() == null ? "upload" : file.getOriginalFilename();
                md5.update(name.getBytes(StandardCharsets.UTF_8));
                md5.update(String.valueOf(file.getSize()).getBytes(StandardCharsets.UTF_8));
            }
            byte[] digest = md5.digest();
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return "-";
        }
    }
}
