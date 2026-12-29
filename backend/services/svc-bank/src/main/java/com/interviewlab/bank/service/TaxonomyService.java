package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.interviewlab.bank.dto.CategorySaveReq;
import com.interviewlab.bank.dto.CategoryVO;
import com.interviewlab.bank.dto.KnowledgeNodeVO;
import com.interviewlab.bank.dto.KnowledgeSaveReq;
import com.interviewlab.bank.dto.PositionSaveReq;
import com.interviewlab.bank.dto.PositionVO;
import com.interviewlab.bank.dto.TagSaveReq;
import com.interviewlab.bank.dto.TagVO;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.KnowledgeNode;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.Tag;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.KnowledgeNodeMapper;
import com.interviewlab.bank.mapper.PositionMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.TagMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 岗位/分类/知识点/标签体系（05 §5.4.2 B1~B3 用户面 + B23~B26 管理面）。
 * 一并承载导入/查询管线的结构解析助手（resolve* 系列），是 07 §4 知识树配额的唯一读取口。
 *
 * <p>资源缺失统一 404 B3102（x3xx 族：分类/知识点/标签不存在——岗位属体系资源沿用同码，
 * 消息语义见 03 §3.4）；唯一键冲突 409 B4105；分类带题删除 409 B4103。</p>
 */
@Service
public class TaxonomyService {

    private final PositionMapper positionMapper;
    private final CategoryMapper categoryMapper;
    private final KnowledgeNodeMapper knowledgeNodeMapper;
    private final TagMapper tagMapper;
    private final QuestionMapper questionMapper;

    public TaxonomyService(PositionMapper positionMapper, CategoryMapper categoryMapper,
                           KnowledgeNodeMapper knowledgeNodeMapper, TagMapper tagMapper,
                           QuestionMapper questionMapper) {
        this.positionMapper = positionMapper;
        this.categoryMapper = categoryMapper;
        this.knowledgeNodeMapper = knowledgeNodeMapper;
        this.tagMapper = tagMapper;
        this.questionMapper = questionMapper;
    }

    // ==================== B1~B3 用户面 ====================

    /** B1 岗位列表（含上架题计数位）。 */
    public List<PositionVO> listPositions() {
        Map<Long, Long> liveCounts = liveCountByPosition();
        return positionMapper.selectList(new LambdaQueryWrapper<Position>()
                        .orderByAsc(Position::getSortOrder).orderByAsc(Position::getId)).stream()
                .map(p -> new PositionVO(p.getId(), p.getCode(), p.getName(), p.getIcon(),
                        p.getDescription(), liveCounts.getOrDefault(p.getId(), 0L),
                        p.getQuestionTarget() == null ? 0 : p.getQuestionTarget(), p.getStatus()))
                .toList();
    }

    /** B2 岗位下分类列表（position code 必填，B1101）。 */
    public List<CategoryVO> listCategories(String positionCode) {
        Position position = requirePositionByCode(positionCode);
        Map<Long, Long> liveCounts = liveCountByCategory();
        return categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                        .eq(Category::getPositionId, position.getId())
                        .orderByAsc(Category::getSortOrder).orderByAsc(Category::getId)).stream()
                .map(c -> new CategoryVO(c.getId(), c.getSlug(), c.getName(), c.getIcon(),
                        c.getDescription(), liveCounts.getOrDefault(c.getId(), 0L),
                        c.getQuestionTarget() == null ? 0 : c.getQuestionTarget()))
                .toList();
    }

    /** B3 知识点树（≤2 级；position code + category slug 必填）。 */
    public List<KnowledgeNodeVO> knowledgeTree(String positionCode, String categorySlug) {
        Position position = requirePositionByCode(positionCode);
        Category category = categoryMapper.selectOne(new LambdaQueryWrapper<Category>()
                .eq(Category::getPositionId, position.getId())
                .eq(Category::getSlug, categorySlug));
        if (category == null) {
            throw new BizException(ErrorCode.B3102);
        }
        List<KnowledgeNode> nodes = knowledgeNodeMapper.selectList(new LambdaQueryWrapper<KnowledgeNode>()
                .eq(KnowledgeNode::getCategoryId, category.getId())
                .orderByAsc(KnowledgeNode::getSortOrder).orderByAsc(KnowledgeNode::getId));
        Map<Long, Long> liveCounts = liveCountByKnowledge();
        Map<Long, List<KnowledgeNode>> children = nodes.stream()
                .filter(n -> n.getParentId() != null && n.getParentId() != 0)
                .collect(Collectors.groupingBy(KnowledgeNode::getParentId, LinkedHashMap::new, Collectors.toList()));
        return nodes.stream()
                .filter(n -> n.getParentId() == null || n.getParentId() == 0)
                .map(root -> toNodeVO(root, 1, children, liveCounts))
                .toList();
    }

    private KnowledgeNodeVO toNodeVO(KnowledgeNode node, int level,
                                     Map<Long, List<KnowledgeNode>> childrenByParent,
                                     Map<Long, Long> liveCounts) {
        List<KnowledgeNodeVO> children = childrenByParent
                .getOrDefault(node.getId(), List.of()).stream()
                .sorted(Comparator.comparing(KnowledgeNode::getSortOrder,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(KnowledgeNode::getId))
                .map(child -> toNodeVO(child, level + 1, childrenByParent, liveCounts))
                .toList();
        return new KnowledgeNodeVO(node.getId(), node.getSlug(), node.getName(), level,
                liveCounts.getOrDefault(node.getId(), 0L),
                node.getTargetCount() == null ? 0 : node.getTargetCount(), children);
    }

    // ==================== 结构解析助手（B4/B6/B7/导入管线共用） ====================

    public Position resolvePosition(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return positionMapper.selectOne(new LambdaQueryWrapper<Position>().eq(Position::getCode, code));
    }

    /** position code 必须存在（B1101）。 */
    public Position requirePositionByCode(String code) {
        Position position = resolvePosition(code);
        if (position == null) {
            throw new BizException(ErrorCode.B1101);
        }
        return position;
    }

    /** 体系资源按 id 取（岗位/分类/知识点/标签共用：缺失 → 404 B3102）。 */
    public Position requirePositionById(Long id) {
        Position position = id == null ? null : positionMapper.selectById(id);
        if (position == null) {
            throw new BizException(ErrorCode.B3102);
        }
        return position;
    }

    public Category resolveCategory(Long positionId, String slug) {
        if (slug == null || slug.isBlank()) {
            return null;
        }
        return categoryMapper.selectOne(new LambdaQueryWrapper<Category>()
                .eq(Category::getPositionId, positionId)
                .eq(Category::getSlug, slug));
    }

    public Category requireCategoryById(Long id) {
        Category category = id == null ? null : categoryMapper.selectById(id);
        if (category == null) {
            throw new BizException(ErrorCode.B3102);
        }
        return category;
    }

    public KnowledgeNode resolveKnowledge(Long positionId, String slug) {
        if (slug == null || slug.isBlank()) {
            return null;
        }
        return knowledgeNodeMapper.selectOne(new LambdaQueryWrapper<KnowledgeNode>()
                .eq(KnowledgeNode::getPositionId, positionId)
                .eq(KnowledgeNode::getSlug, slug));
    }

    /** 企业标签按名称解析（R11/B4 enterpriseTag 共用；type=enterprise 同岗位）。 */
    public Tag resolveEnterpriseTag(Long positionId, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return tagMapper.selectOne(new LambdaQueryWrapper<Tag>()
                .eq(Tag::getPositionId, positionId)
                .eq(Tag::getType, "enterprise")
                .eq(Tag::getName, name));
    }

    public List<Category> categoriesOfPosition(Long positionId) {
        return categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                .eq(Category::getPositionId, positionId)
                .orderByAsc(Category::getSortOrder));
    }

    public List<KnowledgeNode> knowledgeNodesOfPosition(Long positionId) {
        return knowledgeNodeMapper.selectList(new LambdaQueryWrapper<KnowledgeNode>()
                .eq(KnowledgeNode::getPositionId, positionId));
    }

    public Map<Long, Long> liveCountByPosition() {
        return questionMapper.countLiveByPosition().stream().collect(Collectors.toMap(
                row -> ((Number) row.get("pid")).longValue(),
                row -> ((Number) row.get("cnt")).longValue()));
    }

    public Map<Long, Long> liveCountByCategory() {
        return questionMapper.countLiveByCategory().stream().collect(Collectors.toMap(
                row -> ((Number) row.get("cid")).longValue(),
                row -> ((Number) row.get("cnt")).longValue()));
    }

    public Map<Long, Long> liveCountByKnowledge() {
        return questionMapper.countLiveByKnowledge().stream().collect(Collectors.toMap(
                row -> ((Number) row.get("kid")).longValue(),
                row -> ((Number) row.get("cnt")).longValue()));
    }

    // ==================== B23 岗位管理 ====================

    @Transactional
    public Long createPosition(PositionSaveReq req) {
        if (positionMapper.selectCount(new LambdaQueryWrapper<Position>()
                .eq(Position::getCode, req.code())) > 0) {
            throw new BizException(ErrorCode.B4105);
        }
        Position position = new Position();
        position.setCode(req.code());
        position.setQuestionTarget(0);      // 显式默认（DD DEFAULT 0，实体侧不依赖列默认）
        position.setSortOrder(0);
        applyPosition(position, req);
        position.setStatus(1);
        insertSafely(() -> positionMapper.insert(position), ErrorCode.B4105);
        return position.getId();
    }

    @Transactional
    public void updatePosition(long id, PositionSaveReq req) {
        Position position = requirePositionById(id);
        applyPosition(position, req);
        updateSafely(() -> positionMapper.updateById(position), ErrorCode.B4105);
    }

    @Transactional
    public void updatePositionStatus(long id, int status) {
        Position position = requirePositionById(id);
        position.setStatus(status);
        positionMapper.updateById(position);
    }

    private void applyPosition(Position position, PositionSaveReq req) {
        position.setName(req.name());
        position.setIcon(req.icon());
        position.setDescription(req.description());
        if (req.questionTarget() != null) {
            position.setQuestionTarget(req.questionTarget());
        }
        if (req.sortOrder() != null) {
            position.setSortOrder(req.sortOrder());
        }
    }

    // ==================== B24 分类管理 ====================

    @Transactional
    public Long createCategory(long positionId, CategorySaveReq req) {
        requirePositionById(positionId);
        Category category = new Category();
        category.setPositionId(positionId);
        applyCategory(category, req);
        category.setStatus(1);
        insertSafely(() -> categoryMapper.insert(category), ErrorCode.B4105);
        return category.getId();
    }

    @Transactional
    public void updateCategory(long id, CategorySaveReq req) {
        Category category = requireCategoryById(id);
        applyCategory(category, req);
        updateSafely(() -> categoryMapper.updateById(category), ErrorCode.B4105);
    }

    @Transactional
    public void updateCategoryStatus(long id, int status) {
        Category category = requireCategoryById(id);
        category.setStatus(status);
        categoryMapper.updateById(category);
    }

    /** B24 删除：分类下仍有题目（任意状态）→ 409 B4103（04 status 语义：下架替代物理删）。 */
    @Transactional
    public void deleteCategory(long id) {
        requireCategoryById(id);
        long questionCount = questionMapper.selectCount(new LambdaQueryWrapper<Question>()
                .eq(Question::getCategoryId, id));
        if (questionCount > 0) {
            throw new BizException(ErrorCode.B4103);
        }
        knowledgeNodeMapper.delete(new LambdaQueryWrapper<KnowledgeNode>()
                .eq(KnowledgeNode::getCategoryId, id));
        categoryMapper.deleteById(id);
    }

    private void applyCategory(Category category, CategorySaveReq req) {
        category.setName(req.name());
        category.setSlug(req.slug());
        category.setIcon(req.icon());
        category.setDescription(req.description());
        if (req.questionTarget() != null) {
            category.setQuestionTarget(req.questionTarget());
        }
        if (req.sortOrder() != null) {
            category.setSortOrder(req.sortOrder());
        }
    }

    // ==================== B25 知识点管理 ====================

    @Transactional
    public Long createKnowledge(KnowledgeSaveReq req) {
        requirePositionById(req.positionId());
        requireCategoryById(req.categoryId());
        KnowledgeNode node = new KnowledgeNode();
        node.setPositionId(req.positionId());
        node.setCategoryId(req.categoryId());
        node.setParentId(req.parentId() == null ? 0L : req.parentId());
        validateParent(node);
        node.setName(req.name());
        node.setSlug(req.slug());
        node.setTargetCount(req.targetCount() == null ? 0 : req.targetCount());
        node.setSortOrder(req.sortOrder() == null ? 0 : req.sortOrder());
        node.setStatus(1);
        insertSafely(() -> knowledgeNodeMapper.insert(node), ErrorCode.B3102);
        return node.getId();
    }

    @Transactional
    public void updateKnowledge(long id, KnowledgeSaveReq req) {
        KnowledgeNode node = knowledgeNodeMapper.selectById(id);
        if (node == null) {
            throw new BizException(ErrorCode.B3102);
        }
        if (req.categoryId() != null) {
            node.setCategoryId(req.categoryId());
        }
        node.setParentId(req.parentId() == null ? 0L : req.parentId());
        validateParent(node);
        node.setName(req.name());
        node.setSlug(req.slug());
        if (req.targetCount() != null) {
            node.setTargetCount(req.targetCount());
        }
        if (req.sortOrder() != null) {
            node.setSortOrder(req.sortOrder());
        }
        updateSafely(() -> knowledgeNodeMapper.updateById(node), ErrorCode.B3102);
    }

    /** B25 删除：子节点重挂为根（parentId=0）防孤儿；题目引用为逻辑外键不受影响。 */
    @Transactional
    public void deleteKnowledge(long id) {
        KnowledgeNode node = knowledgeNodeMapper.selectById(id);
        if (node == null) {
            throw new BizException(ErrorCode.B3102);
        }
        List<KnowledgeNode> children = knowledgeNodeMapper.selectList(
                new LambdaQueryWrapper<KnowledgeNode>().eq(KnowledgeNode::getParentId, id));
        for (KnowledgeNode child : children) {
            child.setParentId(0L);
            knowledgeNodeMapper.updateById(child);
        }
        knowledgeNodeMapper.deleteById(id);
    }

    /** 父节点校验：必须同分类且为根（≤2 级树，04 knowledge_node 约束）。 */
    private void validateParent(KnowledgeNode node) {
        if (node.getParentId() == null || node.getParentId() == 0) {
            node.setParentId(0L);
            return;
        }
        KnowledgeNode parent = knowledgeNodeMapper.selectById(node.getParentId());
        if (parent == null || !Objects.equals(parent.getCategoryId(), node.getCategoryId())
                || parent.getParentId() != 0) {
            throw new BizException(ErrorCode.B3102);
        }
    }

    // ==================== B26 标签管理 ====================

    @Transactional
    public Long createTag(TagSaveReq req) {
        requirePositionById(req.positionId());
        Tag tag = new Tag();
        tag.setPositionId(req.positionId());
        tag.setName(req.name());
        tag.setType(req.type() == null ? "enterprise" : req.type());
        tag.setHotCount(0);
        tag.setSortOrder(req.sortOrder() == null ? 0 : req.sortOrder());
        tag.setStatus(1);
        insertSafely(() -> tagMapper.insert(tag), ErrorCode.B4105);
        return tag.getId();
    }

    @Transactional
    public void updateTag(long id, TagSaveReq req) {
        Tag tag = tagMapper.selectById(id);
        if (tag == null) {
            throw new BizException(ErrorCode.B3102);
        }
        tag.setName(req.name());
        if (req.type() != null) {
            tag.setType(req.type());
        }
        if (req.sortOrder() != null) {
            tag.setSortOrder(req.sortOrder());
        }
        updateSafely(() -> tagMapper.updateById(tag), ErrorCode.B4105);
    }

    /** B26 标签列表（type/position 过滤）。 */
    public List<TagVO> listTags(String type, String positionCode) {
        LambdaQueryWrapper<Tag> wrapper = new LambdaQueryWrapper<>();
        if (type != null && !type.isBlank()) {
            wrapper.eq(Tag::getType, type);
        }
        if (positionCode != null && !positionCode.isBlank()) {
            wrapper.eq(Tag::getPositionId, requirePositionByCode(positionCode).getId());
        }
        return tagMapper.selectList(wrapper.orderByAsc(Tag::getSortOrder).orderByAsc(Tag::getId)).stream()
                .map(t -> new TagVO(t.getId(), t.getName(), t.getType(), t.getHotCount(), t.getStatus()))
                .toList();
    }

    // ==================== 唯一键冲突兜底 ====================

    /** 先查后插仍可能并发撞唯一键：DuplicateKeyException 兜底为同一注册码（03 §3.4）。 */
    private void insertSafely(Supplier<Integer> insert, ErrorCode conflict) {
        try {
            insert.get();
        } catch (DuplicateKeyException e) {
            throw new BizException(conflict);
        }
    }

    private void updateSafely(Supplier<Integer> update, ErrorCode conflict) {
        try {
            update.get();
        } catch (DuplicateKeyException e) {
            throw new BizException(conflict);
        }
    }
}
