package com.interviewlab.api.contract;

import com.interviewlab.api.contract.dto.AiStatsSummaryDTO;
import com.interviewlab.api.contract.dto.AiTrendDTO;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.api.contract.dto.BankStatsSummaryDTO;
import com.interviewlab.api.contract.dto.BankTrendDTO;
import com.interviewlab.api.contract.dto.ExamStatsSummaryDTO;
import com.interviewlab.api.contract.dto.ExamTrendDTO;
import com.interviewlab.api.contract.dto.LearningStatsSummaryDTO;
import com.interviewlab.api.contract.dto.LearningSummaryDTO;
import com.interviewlab.api.contract.dto.LearningTrendDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.api.contract.dto.UserRefDTO;
import com.interviewlab.api.contract.dto.UserStatsSummaryDTO;
import com.interviewlab.api.contract.dto.UserTrendDTO;
import com.interviewlab.api.contract.dto.WeakCategoryDTO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DTO 契约冻结：字段名与 05 §5 internal 契约逐字段一致（评审机械核对项，03 §8）。
 * record 不可变；字段名漂移 = 契约违约。
 */
class DtoContractTest {

    private static final Map<Class<?>, Set<String>> FIELDS = Map.ofEntries(
            Map.entry(UserRefDTO.class, Set.of("id", "username", "nickname", "role", "status")),
            Map.entry(UserStatsSummaryDTO.class, Set.of("total", "newToday", "disabledCount")),
            Map.entry(UserTrendDTO.class, Set.of("date", "newUsers")),
            Map.entry(QuestionSnapDTO.class, Set.of("id", "title", "difficulty", "positionCode", "categoryId", "categoryName", "status")),
            Map.entry(BankStatsSummaryDTO.class, Set.of("questionTotal", "byPosition", "pendingQc", "blockingQc", "draftCount", "todayImported")),
            Map.entry(BankTrendDTO.class, Set.of("date", "newQuestions")),
            Map.entry(WeakCategoryDTO.class, Set.of("categoryId", "name", "masterRate")),
            Map.entry(LearningSummaryDTO.class, Set.of("learnedCount", "streakDays", "weakCategories")),
            Map.entry(LearningStatsSummaryDTO.class, Set.of("activeUsers7d", "learnedTotal", "todayLearned", "wrongTotal", "favoriteTotal")),
            Map.entry(LearningTrendDTO.class, Set.of("date", "learnOps")),
            Map.entry(ExamStatsSummaryDTO.class, Set.of("attemptTotal", "todayAttempts", "ongoingCount")),
            Map.entry(ExamTrendDTO.class, Set.of("date", "examAttempts")),
            Map.entry(AiStatsSummaryDTO.class, Set.of("todayCalls", "todayTokens", "activeSessions")),
            Map.entry(AiTrendDTO.class, Set.of("date", "aiCalls")),
            Map.entry(AuditLogDTO.class, Set.of("service", "action", "targetType", "targetId", "detail", "ip"))
    );

    @Test
    void all_dtos_should_be_immutable_records_with_frozen_field_names() {
        FIELDS.forEach((type, expectedFields) -> {
            assertThat(type.isRecord()).as(type.getSimpleName() + " 必须是 record（不可变）").isTrue();
            Set<String> components = Stream.of(type.getRecordComponents())
                    .map(c -> c.getName())
                    .collect(Collectors.toSet());
            assertThat(components)
                    .as(type.getSimpleName() + " 字段名与 05 契约一致")
                    .containsExactlyInAnyOrderElementsOf(expectedFields);
        });
    }

    @Test
    void sample_snapshot_fields_should_round_trip() {
        QuestionSnapDTO snap = new QuestionSnapDTO(1L, "Java 基础", 2, "java", 10L, "语言基础", 1);
        assertThat(snap.title()).isEqualTo("Java 基础");
        assertThat(snap.positionCode()).isEqualTo("java");
        assertThat(snap).isEqualTo(new QuestionSnapDTO(1L, "Java 基础", 2, "java", 10L, "语言基础", 1));
        assertThat(snap.hashCode()).isNotZero();
        assertThat(snap.toString()).contains("title");

        LearningSummaryDTO summary = new LearningSummaryDTO(12, 3,
                List.of(new WeakCategoryDTO(7L, "并发编程", 0.42)));
        assertThat(summary.weakCategories()).hasSize(1);
        assertThat(summary.weakCategories().get(0).masterRate()).isEqualTo(0.42);
    }

    /** 逐条构造全部 DTO（构造器/访问器/equals/hashCode/toString 全量过一遍）。 */
    @Test
    void every_dto_should_construct_and_behave_as_value_object() {
        Object[] samples = {
                new UserRefDTO(1L, "alice", "Alice", "USER", 1),
                new UserStatsSummaryDTO(100, 5, 2),
                new UserTrendDTO("2026-12-27", 7),
                new BankStatsSummaryDTO(500, Map.of("java", 500L), 3, 1, 12, 40),
                new BankTrendDTO("2026-12-27", 12),
                new LearningStatsSummaryDTO(6, 120, 15, 8, 30),
                new LearningTrendDTO("2026-12-27", 25),
                new ExamStatsSummaryDTO(40, 6, 2),
                new ExamTrendDTO("2026-12-27", 4),
                new AiStatsSummaryDTO(80, 24000L, 3),
                new AiTrendDTO("2026-12-27", 66),
                new AuditLogDTO("svc-bank", "B14", "question", "123", "创建题目", "10.0.0.2")
        };
        for (Object sample : samples) {
            assertThat(sample).isNotNull();
            assertThat(sample.toString()).isNotBlank();
            assertThat(sample).isEqualTo(sample);
            assertThat(sample.hashCode()).isNotZero();
        }
    }
}
