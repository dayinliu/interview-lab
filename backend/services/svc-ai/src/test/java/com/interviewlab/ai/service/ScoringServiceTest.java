package com.interviewlab.ai.service;

import com.interviewlab.ai.dto.InterviewScoresVO;
import com.interviewlab.ai.dto.ScoreDimensionVO;
import com.interviewlab.ai.integration.AiUpstreamClient;
import com.interviewlab.ai.integration.PromptMessage;
import com.interviewlab.ai.integration.UpstreamException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 评分 L1（算法类 ≥80% 覆盖目标，06 §1）：模型 JSON 解析（合法/围栏/非法/越界/缺 overall）、
 * 加权 overall 回算、本地启发式确定性、上游失败→启发式降级、空转写、
 * 「永不抛出」契约。
 */
class ScoringServiceTest {

    private final AiUpstreamClient upstream = mock(AiUpstreamClient.class);
    private final ScoringService scoringService = new ScoringService(upstream);

    private static final List<ScoringService.QaPair> TRANSCRIPT = List.of(
            new ScoringService.QaPair("请介绍 HashMap 的扩容机制",
                    "HashMap 在 size 超过阈值时扩容为 2 倍；1.8 后引入树化。\n例如：默认容量 16，负载因子 0.75。"),
            new ScoringService.QaPair("线程池核心参数有哪些",
                    "1. corePoolSize；2. maximumPoolSize；3. keepAliveTime；4. workQueue；5. 拒绝策略。"));

    @Test
    void parse_should_read_model_json_and_clamp_scores() {
        String json = """
                {"dimensions":[
                  {"name":"知识深度","score":92,"comment":"扎实"},
                  {"name":"表达结构","score":300,"comment":"越界需钳制"},
                  {"name":"技术广度","score":-5,"comment":"越界需钳制"},
                  {"name":"问题解决","score":70,"comment":"有案例"}],
                 "overall":88,"summary":"良好"}
                """;
        ScoringService.ScoreOutcome outcome = scoringService.parseModelScores(json);
        assertThat(outcome.scores().dimensions())
                .extracting(ScoreDimensionVO::score)
                .containsExactly(92, 100, 0, 70);
        assertThat(outcome.scores().overall()).isEqualTo(88);
        assertThat(outcome.summary()).isEqualTo("良好");
    }

    @Test
    void parse_should_strip_code_fence_and_compute_weighted_overall_when_missing() {
        String fenced = "```json\n"
                + "{\"dimensions\":[{\"name\":\"知识深度\",\"score\":80,\"comment\":\"\"},"
                + "{\"name\":\"表达结构\",\"score\":60,\"comment\":\"\"},"
                + "{\"name\":\"技术广度\",\"score\":60,\"comment\":\"\"},"
                + "{\"name\":\"问题解决\",\"score\":80,\"comment\":\"\"}]}\n```";
        ScoringService.ScoreOutcome outcome = scoringService.parseModelScores(fenced);
        // 加权：80×0.35 + 60×0.2 + 60×0.2 + 80×0.25 = 72
        assertThat(outcome.scores().overall()).isEqualTo(72);
    }

    @Test
    void parse_should_throw_on_invalid_json_and_empty_dimensions() {
        assertThat(scoreFails("not a json {{")).isTrue();
        assertThat(scoreFails("{\"summary\":\"没有维度\"}")).isTrue();
        assertThat(scoreFails("{\"dimensions\":[],\"overall\":10}")).isTrue();
        assertThat(scoreFails("")).isTrue();
    }

    @Test
    void score_should_degrade_to_heuristic_when_upstream_fails_and_never_throw() {
        when(upstream.complete(anyList())).thenThrow(new UpstreamException("upstream down"));

        ScoringService.ScoreOutcome outcome = scoringService.score("java", TRANSCRIPT);

        assertThat(outcome.scores().dimensions()).hasSize(4);
        assertThat(outcome.scores().overall()).isBetween(0, 100);
        // 降级显式标注，不伪造模型评分
        assertThat(outcome.summary()).contains("上游不可用").contains("本地启发式评估");
    }

    @Test
    void score_by_model_should_send_transcript_and_return_parsed_scores() {
        when(upstream.complete(anyList())).thenReturn(new AiUpstreamClient.SyncAnswer(
                "{\"dimensions\":[{\"name\":\"知识深度\",\"score\":90,\"comment\":\"好\"},"
                        + "{\"name\":\"表达结构\",\"score\":80,\"comment\":\"\"},"
                        + "{\"name\":\"技术广度\",\"score\":70,\"comment\":\"\"},"
                        + "{\"name\":\"问题解决\",\"score\":60,\"comment\":\"\"}],"
                        + "\"overall\":77,\"summary\":\"总体不错\"}", 100L, 20L));

        ScoringService.ScoreOutcome outcome = scoringService.score("java", TRANSCRIPT);

        assertThat(outcome.scores().overall()).isEqualTo(77);
        assertThat(outcome.summary()).isEqualTo("总体不错");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PromptMessage>> captor = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(upstream).complete(captor.capture());
        List<PromptMessage> messages = captor.getValue();
        assertThat(messages.get(0).role()).isEqualTo("system");
        assertThat(messages.get(0).content()).contains("java").contains("overall");
        assertThat(messages.get(1).content()).contains("HashMap").contains("候选人");
    }

    @Test
    void heuristic_should_be_deterministic_and_reflect_transcript_metrics() {
        ScoringService.ScoreOutcome first = scoringService.heuristic(TRANSCRIPT);
        ScoringService.ScoreOutcome second = scoringService.heuristic(TRANSCRIPT);
        assertThat(first.scores().overall()).isEqualTo(second.scores().overall());

        // 长答案组的知识深度高于短答案组（40 + min(50, avgLen/4)）
        List<ScoringService.QaPair> shortTranscript = List.of(
                new ScoringService.QaPair("q", "短"));
        assertThat(first.scores().dimensions().get(0).score())
                .isGreaterThan(scoringService.heuristic(shortTranscript)
                        .scores().dimensions().get(0).score());
        // 分数全部落在 0~100
        for (ScoreDimensionVO dimension : first.scores().dimensions()) {
            assertThat(dimension.score()).isBetween(0, 100);
        }
    }

    @Test
    void empty_transcript_should_produce_zero_scores_without_upstream_call() {
        ScoringService.ScoreOutcome outcome = scoringService.score("java", List.of());
        assertThat(outcome.scores().overall()).isZero();
        assertThat(outcome.summary()).contains("无有效问答记录");
        org.mockito.Mockito.verify(upstream, org.mockito.Mockito.never()).complete(anyList());
    }

    @Test
    void weighted_overall_should_skip_missing_dimensions_and_fall_back_to_mean() {
        List<ScoreDimensionVO> partial = List.of(
                new ScoreDimensionVO("知识深度", 80, ""),
                new ScoreDimensionVO("表达结构", 60, ""));
        // 80×0.35 + 60×0.2 = 40；权重归一 0.55 → 72.7 → 73
        assertThat(scoringService.weightedOverall(partial)).isEqualTo(73);
        List<ScoreDimensionVO> unnamed = List.of(
                new ScoreDimensionVO("自定义维度", 50, ""),
                new ScoreDimensionVO("另一个", 100, ""));
        assertThat(scoringService.weightedOverall(unnamed)).isEqualTo(75);
    }

    @Test
    void distinct_terms_should_dedupe_cjk_and_ascii() {
        assertThat(ScoringService.distinctTerms("HashMap HashMap 底层 数组")).isEqualTo(3);
        assertThat(ScoringService.distinctTerms("")).isZero();
        assertThat(ScoringService.distinctTerms(null)).isZero();
    }

    @Test
    void clamp_should_bound_scores() {
        assertThat(ScoringService.clamp(-1)).isZero();
        assertThat(ScoringService.clamp(50)).isEqualTo(50);
        assertThat(ScoringService.clamp(101)).isEqualTo(100);
    }

    private boolean scoreFails(String output) {
        try {
            scoringService.parseModelScores(output);
            return false;
        } catch (IllegalStateException e) {
            return true;
        }
    }
}
