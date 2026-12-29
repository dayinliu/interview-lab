package com.interviewlab.bank.dto;

import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DTO 契约冻结（05 §5.4.2 逐字段机械核对，03 §8 评审项）：
 * record 字段名漂移 = 契约违约；全量构造一遍保证可实例化（评审证据）。
 */
class BankDtoContractTest {

    private static final Map<Class<?>, Set<String>> FIELDS = Map.ofEntries(
            Map.entry(PositionVO.class, Set.of("id", "code", "name", "icon", "description",
                    "questionCount", "questionTarget", "status")),
            Map.entry(CategoryVO.class, Set.of("id", "slug", "name", "icon", "description",
                    "questionCount", "questionTarget")),
            Map.entry(KnowledgeNodeVO.class, Set.of("id", "slug", "name", "level", "questionCount",
                    "targetCount", "children")),
            Map.entry(QuestionBriefVO.class, Set.of("id", "title", "difficulty", "frequency",
                    "tags", "enterpriseTags", "positionCode", "categorySlug", "knowledgeSlug",
                    "viewCount")),
            Map.entry(QuestionDetailVO.class, Set.of("id", "title", "difficulty", "frequency",
                    "tags", "enterpriseTags", "positionCode", "categorySlug", "knowledgeSlug",
                    "viewCount", "stem", "quickAnswer", "deepAnalysis", "caseStudy", "codeExample",
                    "pitfalls", "followUps", "versionDiff", "related", "categoryId")),
            Map.entry(QuestionAdminVO.class, Set.of("id", "title", "categorySlug", "knowledgeSlug",
                    "difficulty", "frequency", "qcStatus", "status", "qualityScore", "updatedAt")),
            Map.entry(QuestionSaveReq.class, Set.of("position", "categorySlug", "knowledgeSlug",
                    "title", "stem", "quickAnswer", "deepAnalysis", "caseStudy", "codeExample",
                    "pitfalls", "followUps", "versionDiff", "relatedKnowledge", "difficulty",
                    "frequency", "tags", "enterpriseTags", "sortOrder")),
            Map.entry(ImportBatchVO.class, Set.of("id", "fileName", "positionCode", "totalCount",
                    "insertCount", "updateCount", "skipCount", "errorCount", "dryRun", "status",
                    "createdAt")),
            Map.entry(ImportErrorItem.class, Set.of("line", "code", "message")),
            Map.entry(ImportResultVO.class, Set.of("batchId", "fileCount", "inserted", "updated",
                    "skipped", "errors")),
            Map.entry(QcIssueVO.class, Set.of("id", "questionId", "ruleCode", "severity", "detail",
                    "status", "createdAt")),
            Map.entry(TagVO.class, Set.of("id", "name", "type", "hotCount", "status")),
            Map.entry(RouteVO.class, Set.of("id", "slug", "name", "description", "level",
                    "estDays", "stageCount", "questionCount")),
            Map.entry(CollectionVO.class, Set.of("id", "slug", "name", "description", "questionCount"))
    );

    @Test
    void all_dtos_should_be_records_with_frozen_field_names() {
        FIELDS.forEach((type, expected) -> {
            assertThat(type.isRecord()).as(type.getSimpleName() + " 必须是 record").isTrue();
            Set<String> components = Stream.of(type.getRecordComponents())
                    .map(RecordComponent::getName).collect(Collectors.toSet());
            assertThat(components).as(type.getSimpleName() + " 字段与 05 契约一致")
                    .containsExactlyInAnyOrderElementsOf(expected);
        });
    }

    @Test
    void every_dto_should_construct_and_behave_as_value_object() {
        Object[] samples = {
                new PositionVO(1L, "java", "Java 后端", "java", "d", 27, 500, 1),
                new CategoryVO(11L, "collections", "集合框架", null, null, 9, 45),
                new KnowledgeNodeVO(102L, "hashmap", "HashMap 原理", 1, 3, 15, List.of()),
                new FollowUpVO("问", "提示"),
                new RelatedVO(1L, "知识点", "slug"),
                new QuestionBriefVO(1L, "题", 2, 2, List.of("t"), List.of("e"), "java",
                        "collections", "hashmap", 5),
                new QuestionDetailVO(1L, "题", 2, 2, List.of(), List.of(), "java", "collections",
                        "hashmap", 5, "stem", "qa", "da", "case", "code", "pits",
                        List.of(new FollowUpVO("q", "h")), "vd",
                        List.of(new RelatedVO(1L, "n", "s")), 11L),
                new QuestionAdminVO(1L, "题", "collections", "hashmap", 2, 2, 1, 2, 100,
                        LocalDateTime.now()),
                new QuestionSaveReq("java", "collections", "hashmap", "t", null, "qa", "da",
                        null, null, null, List.of(), null, null, 2, 2, null, null, 0),
                new ImportErrorItem(3, "B1103", "[R04] 越界"),
                new ImportResultVO(1L, 2, 10, 1, 5, List.of(new ImportErrorItem(1, "B1103", "x"))),
                new ImportBatchVO(1L, "a.json", "java", 16, 16, 0, 0, 0, false, 1, LocalDateTime.now()),
                new ImportBatchDetailVO(1L, "a.json", "java", 16, 16, 0, 0, 0, false, 1,
                        LocalDateTime.now(), List.of()),
                new QcIssueVO(1L, 5L, "R05", 2, "{}", 0, LocalDateTime.now()),
                new QcHandleReq(1),
                new TagVO(1L, "阿里巴巴", "enterprise", 3, 1),
                new RouteVO(1L, "java-sprint-30", "冲刺", "d", 3, 30, 2, 12),
                new RouteStageVO(1L, "阶段", "目标", List.of()),
                new RouteDetailVO(new RouteVO(1L, "s", "n", null, 2, 30, 1, 1), List.of()),
                new CollectionVO(1L, "concurrent-hot", "并发高频", null, 5),
                new CollectionDetailVO(new CollectionVO(1L, "s", "n", null, 1), List.of()),
                new AddedVO(3),
                new QuestionIdsReq(List.of(1L, 2L))
        };
        for (Object sample : samples) {
            assertThat(sample).isNotNull();
            assertThat(sample.toString()).isNotBlank();
            assertThat(sample).isEqualTo(sample);
            assertThat(sample.hashCode()).isNotZero();
        }
    }
}
