package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.bank.dto.FollowUpVO;
import com.interviewlab.bank.dto.QuestionBriefVO;
import com.interviewlab.bank.dto.QuestionDetailVO;
import com.interviewlab.bank.dto.RelatedVO;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.KnowledgeNode;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.QuestionTag;
import com.interviewlab.bank.entity.Tag;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.KnowledgeNodeMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.QuestionTagMapper;
import com.interviewlab.bank.mapper.TagMapper;
import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;

/**
 * 题库用户面查询（05 §5.4.2 B4 列表 / B5 详情 / B6 随机抽题 / B7 全文搜索）。
 *
 * <p>权限口径（05 §2 矩阵）：列表/搜索匿名；详情登录（匿名 → 403 B2101 引导登录）；
 * 随机抽题登录（匿名 → 401 G0201，网关登录必需路由的服务端二次校验）。
 * 列表匿名/登录同构，均无答案字段（01 §4 U5「游客白嫖防线」）。</p>
 */
@Service
public class QuestionQueryService {

    /** 排序白名单（05 §5.2：sort=createdAt|-createdAt，非法值 G0101）。 */
    private static final Set<String> SORT_WHITELIST = Set.of("createdAt", "-createdAt");

    /** B6 随机抽题单次上限（防 ORDER BY RAND 全表扫描被滥用）。 */
    static final int RANDOM_MAX = 50;

    private static final Logger log = LoggerFactory.getLogger(QuestionQueryService.class);

    private final QuestionMapper questionMapper;
    private final QuestionTagMapper questionTagMapper;
    private final CategoryMapper categoryMapper;
    private final KnowledgeNodeMapper knowledgeNodeMapper;
    private final TagMapper tagMapper;
    private final TaxonomyService taxonomyService;
    private final BriefAssembler briefAssembler;
    private final boolean viewCountAsync;
    private final ConcurrentHashMap<Long, LongAdder> pendingViews = new ConcurrentHashMap<>();
    private final ScheduledExecutorService viewFlushExecutor;

    public QuestionQueryService(QuestionMapper questionMapper, QuestionTagMapper questionTagMapper,
                                CategoryMapper categoryMapper, KnowledgeNodeMapper knowledgeNodeMapper,
                                TagMapper tagMapper, TaxonomyService taxonomyService,
                                BriefAssembler briefAssembler) {
        this(questionMapper, questionTagMapper, categoryMapper, knowledgeNodeMapper,
                tagMapper, taxonomyService, briefAssembler, false);
    }

    @Autowired
    public QuestionQueryService(QuestionMapper questionMapper, QuestionTagMapper questionTagMapper,
                                CategoryMapper categoryMapper, KnowledgeNodeMapper knowledgeNodeMapper,
                                TagMapper tagMapper, TaxonomyService taxonomyService,
                                BriefAssembler briefAssembler,
                                @Value("${v2.bank.view-count-async:true}") boolean viewCountAsync) {
        this.questionMapper = questionMapper;
        this.questionTagMapper = questionTagMapper;
        this.categoryMapper = categoryMapper;
        this.knowledgeNodeMapper = knowledgeNodeMapper;
        this.tagMapper = tagMapper;
        this.taxonomyService = taxonomyService;
        this.briefAssembler = briefAssembler;
        this.viewCountAsync = viewCountAsync;
        if (viewCountAsync) {
            this.viewFlushExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "bank-view-count-flush");
                t.setDaemon(true);
                return t;
            });
            this.viewFlushExecutor.scheduleWithFixedDelay(this::flushPendingViews, 1, 1, TimeUnit.SECONDS);
        } else {
            this.viewFlushExecutor = null;
        }
    }

    @PreDestroy
    void shutdownViewFlush() {
        if (viewFlushExecutor != null) {
            viewFlushExecutor.shutdown();
            try {
                viewFlushExecutor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        flushPendingViews();
    }

    void flushPendingViews() {
        if (pendingViews.isEmpty()) {
            return;
        }
        for (Map.Entry<Long, LongAdder> entry : pendingViews.entrySet()) {
            long delta = entry.getValue().sumThenReset();
            if (delta <= 0) {
                continue;
            }
            try {
                questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                        .eq(Question::getId, entry.getKey())
                        .setSql("view_count = view_count + {0}", delta));
            } catch (Exception e) {
                entry.getValue().add(delta);
                log.warn("[Bank] 异步刷写 view_count 失败，已回滚增量等待重试: qid={}, delta={}",
                        entry.getKey(), delta, e);
            }
        }
    }

    /**
     * B4 多维筛选列表（匿名；仅上架题）。
     * 默认排序 sort_order ASC, id ASC；sort=createdAt|-createdAt 走 created_at（05 §5.2）。
     */
    public PageVO<QuestionBriefVO> page(PageReq pageReq, String position, String category, String knowledge,
                                        String tag, String enterpriseTag, Integer difficulty,
                                        Integer frequency, String sort) {
        validateEnumParams(difficulty, frequency);
        if (sort != null && !sort.isBlank() && !SORT_WHITELIST.contains(sort)) {
            throw new BizException(ErrorCode.G0101);
        }
        Position positionEntity = position != null && !position.isBlank()
                ? taxonomyService.requirePositionByCode(position) : null;

        LambdaQueryWrapper<Question> wrapper = new LambdaQueryWrapper<Question>()
                .eq(Question::getStatus, 1);
        if (positionEntity != null) {
            wrapper.eq(Question::getPositionId, positionEntity.getId());
        }
        if (category != null && !category.isBlank()) {
            Category c = resolveCategory(positionEntity, category);
            if (c == null) {
                // 分类参数不合法（不存在或不在目标岗位下，B1101——B4 特有码）
                throw new BizException(ErrorCode.B1101);
            }
            wrapper.eq(Question::getCategoryId, c.getId());
        }
        if (knowledge != null && !knowledge.isBlank()) {
            KnowledgeNode k = resolveKnowledge(positionEntity, knowledge);
            if (k == null) {
                // 知识点未知 → 无命中（B4 特有码不含 B3102）
                return PageVO.empty(pageReq);
            }
            wrapper.eq(Question::getKnowledgeId, k.getId());
        }
        if (tag != null && !tag.isBlank()) {
            // 自由标签按逗号分隔存储字段精确匹配
            wrapper.apply("FIND_IN_SET({0}, tags)", tag);
        }
        if (enterpriseTag != null && !enterpriseTag.isBlank()) {
            Set<Long> ids = questionIdsByEnterpriseTag(enterpriseTag,
                    positionEntity != null ? positionEntity.getId() : null);
            if (ids.isEmpty()) {
                return PageVO.empty(pageReq);
            }
            wrapper.in(Question::getId, ids);
        }
        applySort(wrapper, sort);
        Page<Question> page = questionMapper.selectPage(
                new Page<>(pageReq.getPage(), pageReq.getSize()), wrapper);
        List<QuestionBriefVO> briefs = briefAssembler.assemble(page.getRecords());
        return PageVO.of(briefs, page.getTotal(), pageReq);
    }

    /**
     * B5 题目详情（登录档）：匿名 → 403 B2101；不存在/下架 → 404 B3101（防枚举不区分）。
     * 浏览即 view_count 自增（B4 出参展示位）。
     */
    public QuestionDetailVO detail(long id) {
        if (UserContext.get() == null) {
            throw new BizException(ErrorCode.B2101);
        }
        Question question = questionMapper.selectById(id);
        if (question == null || question.getStatus() == null || question.getStatus() != 1) {
            throw new BizException(ErrorCode.B3101);
        }
        if (viewCountAsync) {
            pendingViews.computeIfAbsent(id, k -> new LongAdder()).increment();
        } else {
            questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                    .eq(Question::getId, id)
                    .setSql("view_count = view_count + 1"));
        }
        question.setViewCount(question.getViewCount() == null ? 1 : question.getViewCount() + 1);
        return toDetail(question);
    }

    /** B6 随机抽题（登录档；count 默认 5，1~50 越界 G0101）。 */
    public List<QuestionBriefVO> random(Integer count, String position, String category, Integer difficulty) {
        if (UserContext.get() == null) {
            throw new BizException(ErrorCode.G0201);
        }
        validateEnumParams(difficulty, null);
        int size = count == null ? 5 : count;
        if (size < 1 || size > RANDOM_MAX) {
            throw new BizException(ErrorCode.G0101);
        }
        Position positionEntity = position != null && !position.isBlank()
                ? taxonomyService.requirePositionByCode(position) : null;
        Long categoryId = null;
        if (category != null && !category.isBlank()) {
            Category c = resolveCategory(positionEntity, category);
            if (c == null) {
                throw new BizException(ErrorCode.B3102);
            }
            categoryId = c.getId();
        }
        return briefAssembler.assemble(questionMapper.sampleRandom(
                positionEntity != null ? positionEntity.getId() : null, categoryId, difficulty, size));
    }

    /** B7 全文搜索（匿名；q 必填 G0101；ngram 全文相关度排序；仅上架题）。 */
    public PageVO<QuestionBriefVO> search(String q, String position, PageReq pageReq) {
        if (q == null || q.isBlank()) {
            throw new BizException(ErrorCode.G0101);
        }
        Long positionId = null;
        if (position != null && !position.isBlank()) {
            positionId = taxonomyService.requirePositionByCode(position).getId();
        }
        String keyword = q.trim();
        long total = questionMapper.countByFulltext(keyword, positionId);
        List<Question> records = total == 0 ? List.of()
                : questionMapper.searchByFulltext(keyword, positionId, pageReq.getSize(), pageReq.offset());
        List<QuestionBriefVO> briefs = briefAssembler.assemble(records);
        return PageVO.of(briefs, total, pageReq);
    }

    // ==================== 详情装配 ====================

    /** 实体 → B5 全字段详情（followUps JSON 解析、related_ids 解析为 {id,name,slug}）。 */
    public QuestionDetailVO toDetail(Question q) {
        QuestionBriefVO brief = briefAssembler.assembleOne(q);
        List<FollowUpVO> followUps = JsonUtil.readFollowUps(q.getFollowUps()).stream()
                .map(m -> new FollowUpVO(m.get("question"), m.get("hint")))
                .toList();
        List<RelatedVO> related = resolveRelated(q);
        return new QuestionDetailVO(brief.id(), brief.title(), brief.difficulty(), brief.frequency(),
                brief.tags(), brief.enterpriseTags(), brief.positionCode(), brief.categorySlug(),
                brief.knowledgeSlug(), brief.viewCount(),
                q.getStem(), q.getQuickAnswer(), q.getDeepAnalysis(), q.getCaseStudy(),
                q.getCodeExample(), q.getPitfalls(), followUps, q.getVersionDiff(),
                related, q.getCategoryId());
    }

    private List<RelatedVO> resolveRelated(Question q) {
        List<Long> ids = JsonUtil.readLongArray(q.getRelatedIds());
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, KnowledgeNode> nodes = taxonomyService.knowledgeNodesOfPosition(q.getPositionId()).stream()
                .collect(Collectors.toMap(KnowledgeNode::getId, n -> n));
        List<RelatedVO> out = new ArrayList<>();
        for (Long id : ids) {
            KnowledgeNode node = nodes.get(id);
            if (node != null) {
                out.add(new RelatedVO(node.getId(), node.getName(), node.getSlug()));
            }
        }
        return out;
    }

    // ==================== 内部工具 ====================

    private void validateEnumParams(Integer difficulty, Integer frequency) {
        if (difficulty != null && (difficulty < 1 || difficulty > 3)) {
            throw new BizException(ErrorCode.B1102);
        }
        if (frequency != null && (frequency < 1 || frequency > 3)) {
            throw new BizException(ErrorCode.B1102);
        }
    }

    /** category 解析：指定岗位时须属于该岗位；未指定岗位时按 slug 取首条（uk 为岗位内唯一）。 */
    private Category resolveCategory(Position positionEntity, String slug) {
        if (positionEntity != null) {
            return taxonomyService.resolveCategory(positionEntity.getId(), slug);
        }
        return categoryMapper.selectOne(new LambdaQueryWrapper<Category>()
                .eq(Category::getSlug, slug)
                .orderByAsc(Category::getId)
                .last("LIMIT 1"));
    }

    /** 知识点解析：未指定岗位且 slug 无法无歧义定位 → null（无命中）。 */
    private KnowledgeNode resolveKnowledge(Position positionEntity, String slug) {
        if (positionEntity != null) {
            return taxonomyService.resolveKnowledge(positionEntity.getId(), slug);
        }
        return knowledgeNodeMapper.selectOne(new LambdaQueryWrapper<KnowledgeNode>()
                .eq(KnowledgeNode::getSlug, slug)
                .orderByAsc(KnowledgeNode::getId)
                .last("LIMIT 1"));
    }

    /** 企业标签 → 关联题 id 集（tag 表 type=enterprise 名称匹配）。 */
    private Set<Long> questionIdsByEnterpriseTag(String name, Long positionId) {
        LambdaQueryWrapper<Tag> wrapper = new LambdaQueryWrapper<Tag>()
                .eq(Tag::getType, "enterprise")
                .eq(Tag::getName, name);
        if (positionId != null) {
            wrapper.eq(Tag::getPositionId, positionId);
        }
        List<Tag> tags = tagMapper.selectList(wrapper);
        if (tags.isEmpty()) {
            return Set.of();
        }
        return questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                        .in(QuestionTag::getTagId, tags.stream().map(Tag::getId).toList())).stream()
                .map(QuestionTag::getQuestionId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private void applySort(LambdaQueryWrapper<Question> wrapper, String sort) {
        if (sort == null || sort.isBlank()) {
            wrapper.orderByAsc(Question::getSortOrder).orderByAsc(Question::getId);
        } else if ("createdAt".equals(sort)) {
            wrapper.orderByAsc(Question::getCreatedAt).orderByAsc(Question::getId);
        } else if ("-createdAt".equals(sort)) {
            wrapper.orderByDesc(Question::getCreatedAt).orderByDesc(Question::getId);
        }
    }
}
