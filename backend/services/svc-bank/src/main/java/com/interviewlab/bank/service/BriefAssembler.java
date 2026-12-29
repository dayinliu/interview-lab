package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.interviewlab.bank.dto.QuestionBriefVO;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.KnowledgeNode;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.QuestionTag;
import com.interviewlab.bank.entity.Tag;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.KnowledgeNodeMapper;
import com.interviewlab.bank.mapper.PositionMapper;
import com.interviewlab.bank.mapper.QuestionTagMapper;
import com.interviewlab.bank.mapper.TagMapper;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 题目列表项装配器（B4/B6/B7/B9/B11 共用）：tags 逗号拆分 + enterpriseTags 经
 * question_tag/tag 批量解析 + 岗位/分类/知识点 slug 批量回填（免 N+1）。
 */
@Component
public class BriefAssembler {

    private final PositionMapper positionMapper;
    private final CategoryMapper categoryMapper;
    private final KnowledgeNodeMapper knowledgeNodeMapper;
    private final QuestionTagMapper questionTagMapper;
    private final TagMapper tagMapper;

    public BriefAssembler(PositionMapper positionMapper, CategoryMapper categoryMapper,
                          KnowledgeNodeMapper knowledgeNodeMapper, QuestionTagMapper questionTagMapper,
                          TagMapper tagMapper) {
        this.positionMapper = positionMapper;
        this.categoryMapper = categoryMapper;
        this.knowledgeNodeMapper = knowledgeNodeMapper;
        this.questionTagMapper = questionTagMapper;
        this.tagMapper = tagMapper;
    }

    /** 批量装配（保持入参顺序）。 */
    public List<QuestionBriefVO> assemble(List<Question> questions) {
        if (questions == null || questions.isEmpty()) {
            return List.of();
        }
        Map<Long, Position> positions = loadByIds(questions.stream()
                .map(Question::getPositionId).toList(), positionMapper::selectBatchIds);
        Map<Long, Category> categories = loadByIds(questions.stream()
                .map(Question::getCategoryId).toList(), categoryMapper::selectBatchIds);
        List<Long> knowledgeIds = questions.stream()
                .map(Question::getKnowledgeId).filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, KnowledgeNode> knowledges = knowledgeIds.isEmpty() ? Map.of()
                : loadByIds(knowledgeIds, knowledgeNodeMapper::selectBatchIds);

        List<Long> questionIds = questions.stream().map(Question::getId).toList();
        Map<Long, List<String>> enterpriseTagsByQuestion = loadEnterpriseTags(questionIds);

        return questions.stream().map(q -> {
            Position position = positions.get(q.getPositionId());
            Category category = categories.get(q.getCategoryId());
            KnowledgeNode knowledge = q.getKnowledgeId() == null ? null : knowledges.get(q.getKnowledgeId());
            return new QuestionBriefVO(
                    q.getId(),
                    q.getTitle(),
                    q.getDifficulty(),
                    q.getFrequency(),
                    splitTags(q.getTags()),
                    enterpriseTagsByQuestion.getOrDefault(q.getId(), List.of()),
                    position != null ? position.getCode() : null,
                    category != null ? category.getSlug() : null,
                    knowledge != null ? knowledge.getSlug() : null,
                    q.getViewCount());
        }).toList();
    }

    /** 单题装配（B5 详情页 Brief 部分复用）。 */
    public QuestionBriefVO assembleOne(Question q) {
        return assemble(List.of(q)).get(0);
    }

    /** 企业标签批量解析：question_id → tag 名称列表。 */
    public Map<Long, List<String>> loadEnterpriseTags(Collection<Long> questionIds) {
        if (questionIds == null || questionIds.isEmpty()) {
            return Map.of();
        }
        List<QuestionTag> links = questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                .in(QuestionTag::getQuestionId, questionIds));
        if (links.isEmpty()) {
            return Map.of();
        }
        Map<Long, Tag> tagsById = loadByIds(
                links.stream().map(QuestionTag::getTagId).distinct().toList(), tagMapper::selectBatchIds);
        return links.stream().collect(Collectors.groupingBy(
                QuestionTag::getQuestionId,
                Collectors.mapping(
                        link -> {
                            Tag tag = tagsById.get(link.getTagId());
                            return tag != null ? tag.getName() : "";
                        },
                        Collectors.filtering(name -> !name.isEmpty(), Collectors.toList()))));
    }

    /** tags 列（逗号分隔存储 → 数组出参）。 */
    public static List<String> splitTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(tags.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static <T> Map<Long, T> loadByIds(Collection<Long> ids, Function<Collection<Long>, List<T>> loader) {
        List<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Collections.emptyMap();
        }
        return loader.apply(distinct).stream()
                .collect(Collectors.toMap(v -> idOf(v), Function.identity(), (a, b) -> a));
    }

    private static Long idOf(Object entity) {
        if (entity instanceof Position p) {
            return p.getId();
        }
        if (entity instanceof Category c) {
            return c.getId();
        }
        if (entity instanceof KnowledgeNode k) {
            return k.getId();
        }
        if (entity instanceof Tag t) {
            return t.getId();
        }
        throw new IllegalArgumentException("不支持的实体类型: " + entity.getClass());
    }
}
