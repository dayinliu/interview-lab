package com.interviewlab.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.ai.dto.InterviewScoresVO;
import com.interviewlab.ai.dto.ScoreDimensionVO;
import com.interviewlab.ai.integration.AiUpstreamClient;
import com.interviewlab.ai.integration.PromptMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 模拟面试评分服务（05 I11/I12；06 §1 L1 算法类 ≥80% 覆盖目标）。
 *
 * <p><b>主路径</b>：上游模型按严格 JSON schema 产出四维评分（知识深度 0.35 /
 * 表达结构 0.20 / 技术广度 0.20 / 问题解决 0.25 加权 overall）；
 * <b>降级路径</b>：上游失败/超时/JSON 解析失败 → 本地启发式评估（基于转写文本的
 * 确定性统计指标：答案长度、分点标记密度、独立用词广度、实例/案例词命中），
 * summary 显式标注「上游不可用，本次采用本地启发式评估」——不伪造上游评分，
 * 不使用静态假数据（05 I12 DONE 报告可渲染、可解释）。</p>
 *
 * <p>本类保证<b>永不抛出</b>：评分是异步收尾任务，任何异常都收敛为本地评估，
 * 报告最终可达 DONE（熔断降级真实断言的落点）。</p>
 */
@Service
public class ScoringService {

    private static final Logger log = LoggerFactory.getLogger(ScoringService.class);

    /** 四维评分定义（与 04 §3.5 scores JSON 注释、J6「四维分数渲染」对齐）。 */
    static final String[] DIMENSION_NAMES = {"知识深度", "表达结构", "技术广度", "问题解决"};
    static final double[] DIMENSION_WEIGHTS = {0.35, 0.20, 0.20, 0.25};

    static final int SCORE_MIN = 0;
    static final int SCORE_MAX = 100;

    /** 启发式：实例/案例语标记（问题解决维度）。 */
    static final String[] EXAMPLE_MARKERS = {
            "例如", "比如", "举例", "实例", "案例", "实践中", "实际项目", "场景", "代码"};

    /** 启发式：分点/结构标记（表达结构维度）。 */
    static final Pattern STRUCTURE_MARKER = Pattern.compile("(^|\\n)\\s*((\\d+[.、])|[-*•]|（?[一二三四五六七八九十]+[）、.])");

    private final AiUpstreamClient upstream;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ScoringService(AiUpstreamClient upstream) {
        this.upstream = upstream;
    }

    /** 问答对（转写单元：assistant 提问 + user 应答）。 */
    public record QaPair(String question, String answer) {
    }

    /** 评分产物：四维 + overall + 综合评语。 */
    public record ScoreOutcome(InterviewScoresVO scores, String summary) {
    }

    /**
     * 评分入口：模型优先，降级本地启发式；任何路径不抛出。
     */
    public ScoreOutcome score(String positionCode, List<QaPair> transcript) {
        if (transcript == null || transcript.isEmpty()) {
            return emptyTranscriptOutcome();
        }
        try {
            return scoreByModel(positionCode, transcript);
        } catch (Exception e) {
            log.warn("[Scoring] 上游评分失败，降级本地启发式: {}", e.toString());
            return heuristic(transcript);
        }
    }

    // ==================== 模型评分 ====================

    private ScoreOutcome scoreByModel(String positionCode, List<QaPair> transcript) {
        List<PromptMessage> messages = new ArrayList<>();
        messages.add(PromptMessage.system(scoringInstruction(positionCode)));
        StringBuilder user = new StringBuilder("以下是本场模拟面试的完整问答记录，请评分：\n");
        int round = 1;
        for (QaPair pair : transcript) {
            user.append("【第").append(round++).append("轮】\n面试官：")
                    .append(pair.question()).append("\n候选人：")
                    .append(pair.answer()).append('\n');
        }
        messages.add(PromptMessage.user(user.toString()));
        AiUpstreamClient.SyncAnswer answer = upstream.complete(messages);
        return parseModelScores(answer.content());
    }

    private String scoringInstruction(String positionCode) {
        return "你是资深技术面试官，对岗位 " + positionCode + " 的模拟面试作答评分。"
                + "只输出 JSON（无任何其他文本），结构："
                + "{\"dimensions\":[{\"name\":\"知识深度\",\"score\":0,\"comment\":\"≤50字\"},"
                + "{\"name\":\"表达结构\",...},{\"name\":\"技术广度\",...},{\"name\":\"问题解决\",...}],"
                + "\"overall\":0,\"summary\":\"综合评语与改进建议，150字内\"}。"
                + "score 为 0~100 整数，overall 为四维加权综合（知识深度 0.35/表达结构 0.20/"
                + "技术广度 0.20/问题解决 0.25）。";
    }

    /**
     * 解析模型 JSON 评分（L1 重点用例）：非法 JSON / 缺 dimensions → 抛出触发降级；
     * 分数越界 clamp 到 0~100；缺 overall → 按维度加权回算。
     */
    ScoreOutcome parseModelScores(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("模型评分输出为空");
        }
        // 剥离可能的 ```json 围栏
        String json = content.trim();
        if (json.startsWith("```")) {
            json = json.replaceFirst("^```(json)?", "").replaceFirst("```$", "").trim();
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("模型评分输出非合法 JSON: " + e.getClass().getSimpleName(), e);
        }
        JsonNode dimensionsNode = root.path("dimensions");
        if (!dimensionsNode.isArray() || dimensionsNode.isEmpty()) {
            throw new IllegalStateException("模型评分缺少 dimensions 数组");
        }
        List<ScoreDimensionVO> dimensions = new ArrayList<>();
        for (JsonNode item : dimensionsNode) {
            String name = item.path("name").asText("");
            if (name.isBlank()) {
                continue;
            }
            int score = clamp(item.path("score").asInt(-1));
            if (score < 0) {
                continue;
            }
            dimensions.add(new ScoreDimensionVO(name, score, item.path("comment").asText("")));
        }
        if (dimensions.isEmpty()) {
            throw new IllegalStateException("模型评分无有效维度");
        }
        Integer overall = null;
        JsonNode overallNode = root.path("overall");
        if (overallNode.isInt()) {
            overall = clamp(overallNode.asInt());
        } else {
            overall = weightedOverall(dimensions);
        }
        String summary = root.path("summary").asText("");
        return new ScoreOutcome(new InterviewScoresVO(dimensions, overall), summary);
    }

    // ==================== 本地启发式（降级路径，确定性算法） ====================

    /**
     * 本地启发式评估（确定性、可解释，仅降级使用）：
     * <ul>
     *   <li>知识深度 = 40 + min(50, 平均答案字数/4)（200 字答满 90）；</li>
     *   <li>表达结构 = 45 + 分点标记覆盖率（含列表/序号标记的答案占比 ×45）；</li>
     *   <li>技术广度 = 40 + min(50, 平均独立用词数×3)（按非中文词边界切分去重）；</li>
     *   <li>问题解决 = 45 + 实例/案例语记命中种数×12（封顶 90）。</li>
     * </ul>
     * overall = 四维加权均值（四舍五入）。
     */
    ScoreOutcome heuristic(List<QaPair> transcript) {
        int n = transcript.size();
        double avgLength = transcript.stream().mapToInt(p -> p.answer().length()).average().orElse(0);
        long structuredCount = transcript.stream()
                .filter(p -> STRUCTURE_MARKER.matcher(p.answer()).find()
                        || p.answer().contains("；") || p.answer().contains(";"))
                .count();
        double structureRatio = (double) structuredCount / n;
        double avgDistinctTerms = transcript.stream()
                .mapToInt(p -> distinctTerms(p.answer()))
                .average().orElse(0);
        long exampleHits = transcript.stream()
                .flatMap(p -> {
                    Set<String> hits = new HashSet<>();
                    for (String marker : EXAMPLE_MARKERS) {
                        if (p.answer().contains(marker)) {
                            hits.add(marker);
                        }
                    }
                    return hits.stream();
                })
                .distinct().count();

        int depth = clamp((int) (40 + Math.min(50, avgLength / 4)));
        int structure = clamp((int) (45 + structureRatio * 45));
        int breadth = clamp((int) (40 + Math.min(50, avgDistinctTerms * 3)));
        int solving = clamp((int) (45 + Math.min(exampleHits * 12, 45)));

        List<ScoreDimensionVO> dimensions = List.of(
                new ScoreDimensionVO(DIMENSION_NAMES[0], depth, "按平均作答篇幅与展开程度估算"),
                new ScoreDimensionVO(DIMENSION_NAMES[1], structure, "按分点/分层表达占比估算"),
                new ScoreDimensionVO(DIMENSION_NAMES[2], breadth, "按独立用词广度估算"),
                new ScoreDimensionVO(DIMENSION_NAMES[3], solving, "按实例/案例语记命中估算"));
        int overall = weightedOverall(dimensions);
        String summary = "上游不可用，本次采用本地启发式评估（分值仅供参考）：共 " + n
                + " 轮问答，平均作答 " + (int) avgLength + " 字；建议网络恢复后重新面试获得模型评分。";
        log.info("[Scoring] 本地启发式评分完成 rounds={} overall={}", n, overall);
        return new ScoreOutcome(new InterviewScoresVO(dimensions, overall), summary);
    }

    private ScoreOutcome emptyTranscriptOutcome() {
        List<ScoreDimensionVO> dimensions = List.of(
                new ScoreDimensionVO(DIMENSION_NAMES[0], 0, "无有效作答"),
                new ScoreDimensionVO(DIMENSION_NAMES[1], 0, "无有效作答"),
                new ScoreDimensionVO(DIMENSION_NAMES[2], 0, "无有效作答"),
                new ScoreDimensionVO(DIMENSION_NAMES[3], 0, "无有效作答"));
        return new ScoreOutcome(new InterviewScoresVO(dimensions, 0),
                "无有效问答记录，请重新面试。");
    }

    // ==================== 共用纯函数 ====================

    /** 四维加权 overall（缺维按已有维度权重归一；L1 直接断言）。 */
    int weightedOverall(List<ScoreDimensionVO> dimensions) {
        double weightedSum = 0;
        double weightSum = 0;
        for (int i = 0; i < DIMENSION_NAMES.length; i++) {
            for (ScoreDimensionVO dimension : dimensions) {
                if (DIMENSION_NAMES[i].equals(dimension.name()) && dimension.score() != null) {
                    weightedSum += dimension.score() * DIMENSION_WEIGHTS[i];
                    weightSum += DIMENSION_WEIGHTS[i];
                    break;
                }
            }
        }
        if (weightSum <= 0) {
            // 非四维命名：按简单均值
            return (int) Math.round(dimensions.stream()
                    .filter(d -> d.score() != null)
                    .mapToInt(ScoreDimensionVO::score).average().orElse(0));
        }
        return (int) Math.round(weightedSum / weightSum);
    }

    static int clamp(int score) {
        return Math.max(SCORE_MIN, Math.min(SCORE_MAX, score));
    }

    /** 独立用词数（连续 CJK 段 ≥2 字 + ASCII 词 ≥2 字母，去重，广度指标）。 */
    static int distinctTerms(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        Set<String> terms = new HashSet<>();
        java.util.regex.Matcher cjk = Pattern.compile("[\\u4e00-\\u9fa5]{2,}").matcher(text);
        while (cjk.find()) {
            String segment = cjk.group();
            for (int i = 0; i + 2 <= segment.length(); i += 2) {
                terms.add(segment.substring(i, i + 2));
            }
        }
        java.util.regex.Matcher ascii = Pattern.compile("[A-Za-z]{2,}").matcher(text);
        while (ascii.find()) {
            terms.add(ascii.group().toLowerCase(Locale.ROOT));
        }
        return terms.size();
    }
}
