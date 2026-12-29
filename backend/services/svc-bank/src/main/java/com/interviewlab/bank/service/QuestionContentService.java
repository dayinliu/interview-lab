package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.QuestionTag;
import com.interviewlab.bank.entity.Tag;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.QuestionTagMapper;
import com.interviewlab.bank.mapper.TagMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 题目 9 维内容落库与标签关联维护（导入 upsert / B14 手工建题共用，保证双入口一致）。
 */
@Service
public class QuestionContentService {

    private final QuestionMapper questionMapper;
    private final QuestionTagMapper questionTagMapper;
    private final TagMapper tagMapper;

    public QuestionContentService(QuestionMapper questionMapper, QuestionTagMapper questionTagMapper,
                                  TagMapper tagMapper) {
        this.questionMapper = questionMapper;
        this.questionTagMapper = questionTagMapper;
        this.tagMapper = tagMapper;
    }

    /**
     * 将 ParsedQuestion 的 9 维内容与元数据落到实体（snake_case 列映射，04 §5 权威表）。
     * followUps → JSON 列；relatedKnowledge slug → knowledge id JSON 列（调用方完成 slug 解析）。
     *
     * @param effectiveFrequency 机检后的频度（R05 可能降级）
     * @param knowledgeIds       relatedKnowledge 已解析的知识点 id（按原顺序）
     */
    public void applyContent(Question entity, ParsedQuestion q, int effectiveFrequency,
                             Long knowledgeId, List<Long> knowledgeIds) {
        entity.setKnowledgeId(knowledgeId);
        entity.setTitle(q.title());
        entity.setStem(q.stem());
        entity.setQuickAnswer(q.quickAnswer());
        entity.setDeepAnalysis(q.deepAnalysis());
        entity.setCaseStudy(q.caseStudy());
        entity.setCodeExample(q.codeExample());
        entity.setPitfalls(q.pitfalls());
        entity.setFollowUps(q.followUps() == null ? "[]"
                : JsonUtil.write(q.followUps().stream()
                        .map(fu -> Map.of("question", nvl(fu.question()), "hint", nvl(fu.hint())))
                        .toList()));
        entity.setVersionDiff(q.versionDiff());
        entity.setRelatedIds(JsonUtil.write(knowledgeIds == null ? List.of() : knowledgeIds));
        entity.setDifficulty(q.difficulty());
        entity.setFrequency(effectiveFrequency);
        entity.setTags(joinTags(q.tags()));
    }

    /** 重建题目-企业标签关联（幂等：全删重插；返回本组涉及的 tag id 集）。 */
    @Transactional
    public Set<Long> rebuildQuestionTags(long questionId, Long positionId, List<String> enterpriseTags) {
        List<QuestionTag> existing = questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                .eq(QuestionTag::getQuestionId, questionId));
        if (!existing.isEmpty()) {
            questionTagMapper.delete(new LambdaQueryWrapper<QuestionTag>()
                    .eq(QuestionTag::getQuestionId, questionId));
        }
        Set<Long> touched = new LinkedHashSet<>();
        existing.forEach(link -> touched.add(link.getTagId()));
        if (enterpriseTags != null && !enterpriseTags.isEmpty()) {
            Set<String> seen = new LinkedHashSet<>();
            for (String name : enterpriseTags) {
                if (name == null || name.isBlank() || !seen.add(name.trim())) {
                    continue;
                }
                Tag tag = tagMapper.selectOne(new LambdaQueryWrapper<Tag>()
                        .eq(Tag::getPositionId, positionId)
                        .eq(Tag::getType, "enterprise")
                        .eq(Tag::getName, name.trim()));
                if (tag == null) {
                    continue;   // R11 已拦截，防御性跳过
                }
                QuestionTag link = new QuestionTag();
                link.setQuestionId(questionId);
                link.setTagId(tag.getId());
                questionTagMapper.insert(link);
                touched.add(tag.getId());
            }
        }
        return touched;
    }

    /** 刷新冗余 hot_count（04 tag.hot_count：导入/编辑时维护）。 */
    @Transactional
    public void refreshTagHotCounts(Set<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return;
        }
        for (Long tagId : tagIds) {
            long count = questionTagMapper.selectCount(new LambdaQueryWrapper<QuestionTag>()
                    .eq(QuestionTag::getTagId, tagId));
            Tag tag = tagMapper.selectById(tagId);
            if (tag != null) {
                tag.setHotCount((int) count);
                tagMapper.updateById(tag);
            }
        }
    }

    /** tags 自由标签：去空白去重，逗号拼接（5×12+4=64 ≤ VARCHAR(200)）。 */
    public static String joinTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        for (String tag : tags) {
            String trimmed = tag == null ? "" : tag.trim();
            if (!trimmed.isEmpty() && seen.add(trimmed)) {
                out.add(trimmed);
            }
        }
        return out.isEmpty() ? null : String.join(",", out);
    }

    /** 相同 biz_key 的既有题按 id 索引（导入批次内容哈希判定）。 */
    public Question findByBizKey(String bizKey) {
        return questionMapper.selectOne(new LambdaQueryWrapper<Question>()
                .eq(Question::getBizKey, bizKey)
                .last("LIMIT 1"));
    }

    /** 题目已挂企业标签实体列表（存储行 content_hash 重建 / 编辑视图回显共用）。 */
    public List<Tag> tagsOfQuestion(long questionId) {
        List<QuestionTag> links = questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                .eq(QuestionTag::getQuestionId, questionId));
        if (links.isEmpty()) {
            return List.of();
        }
        List<Long> tagIds = links.stream().map(QuestionTag::getTagId).distinct().toList();
        return tagIds.isEmpty() ? List.of() : tagMapper.selectBatchIds(tagIds);
    }

    private static String nvl(String s) {
        return s != null ? s : "";
    }
}
