package com.interviewlab.bank.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.bank.service.qc.QcContext;
import com.interviewlab.bank.service.qc.QcRuleEngine;
import com.interviewlab.bank.service.qc.QcVerdict;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 样例数据合规性（07 标杆 4 题 + ≥20 道样例，任务 AC2 的夹具自证）：
 * 全部 src/test/resources/samples/*-benchmark/-extra 文件在「seed 知识树 + 冻结白名单」
 * 上下文下必须零阻断（bad-*.json 负例夹具不参与本套件，由导入 IT 逐条断言）。
 * 该测试同时是 M2 验收「样例导入全绿」的离线等价预演。
 */
class SampleDataConformanceTest {

    /** seed-bank-taxonomy.sql 中登记的知识点 slug（岗位 → slug 集）。 */
    private static final Map<String, Set<String>> SEED_TREE = Map.of(
            "java", Set.of("list-set", "hashmap", "concurrent-hashmap", "queue-and-others",
                    "data-types", "boxing-cache", "thread-basics", "synchronized-lock", "volatile-jmm",
                    "thread-pool", "aqs-cas", "threadlocal", "memory-areas", "class-loading",
                    "gc-collectors", "index", "transaction-lock", "redis-datatypes", "persistence",
                    "cache-problems", "ioc-aop", "bean-lifecycle", "spring-tx", "distributed-theory",
                    "gateway-ratelimit", "mq-basics", "scenario-design"),
            "frontend", Set.of("box-model-bfc", "types-scope", "prototype-closure", "event-loop",
                    "handwritten", "ts-type-system", "reactivity", "component-communicate",
                    "browser-render", "build-tools", "handwriting", "composition-api", "es6-features"));

    /** seed 中登记的企业标签（岗位 → 名称集，R11 判定域）。 */
    private static final Map<String, Set<String>> SEED_ENTERPRISE_TAGS = Map.of(
            "java", Set.of("阿里巴巴", "字节跳动", "美团"),
            "frontend", Set.of("腾讯", "拼多多"));

    /** seed 中登记的分类 slug（岗位 → 分类集）。 */
    private static final Map<String, Set<String>> SEED_CATEGORIES = Map.of(
            "java", Set.of("java-basics", "collections", "concurrent", "jvm", "mysql", "redis",
                    "spring", "distributed", "mq", "design"),
            "frontend", Set.of("html-css", "js-core", "typescript", "vue3", "browser-network",
                    "engineering", "coding"));

    /** application.yml 冻结白名单（07 §4.4：Java 32 / 前端 24）。 */
    private static final Set<String> JAVA_WHITELIST = Set.of(
            "data-types", "string", "oop", "exception", "list-set", "hashmap", "concurrent-hashmap",
            "queue-and-others", "thread-basics", "synchronized-lock", "volatile-jmm", "thread-pool",
            "aqs-cas", "threadlocal", "memory-areas", "class-loading", "gc-collectors",
            "tuning-troubleshooting", "index", "transaction-lock", "sql-optimization",
            "log-replication", "redis-datatypes", "persistence", "cache-problems",
            "distributed-lock-cluster", "ioc-aop", "bean-lifecycle", "spring-tx",
            "springboot-internals", "distributed-theory", "gateway-ratelimit");
    private static final Set<String> FRONTEND_WHITELIST = Set.of(
            "box-model-bfc", "flex-grid", "responsive", "types-scope", "prototype-closure",
            "event-loop", "this-context", "es6-features", "handwritten", "ts-type-system",
            "ts-generics-tools", "reactivity", "component-communicate", "composition-api",
            "router-pinia", "vue-performance", "browser-render", "browser-events", "http-https",
            "cache-storage", "frontend-security", "build-tools", "fe-performance", "handwriting");

    private static final QcRuleEngine ENGINE = QcRuleEngine.withDefaults();

    private static final List<Path> sampleFiles = new ArrayList<>();
    private static int sampleCount;

    @BeforeAll
    static void collectSampleFiles() throws IOException {
        Path dir = Paths.get("src", "test", "resources", "samples");
        assertThat(dir).as("样例目录存在").exists();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> {
                String name = p.getFileName().toString();
                return (name.contains("benchmark") || name.contains("extra"))
                        && name.endsWith(".json");
            }).sorted().forEach(sampleFiles::add);
        }
        assertThat(sampleFiles.size()).as("标杆+样例文件数").isGreaterThanOrEqualTo(8);
        for (Path file : sampleFiles) {
            JsonNode root = JsonUtil.MAPPER.readTree(Files.readString(file));
            sampleCount += root.path("questions").size();
        }
        assertThat(sampleCount).as("标杆4 + 样例≥20").isGreaterThanOrEqualTo(24);
    }

    @Test
    void all_samples_should_pass_machine_check_with_zero_blocking() throws IOException {
        List<String> failures = new ArrayList<>();
        for (Path file : sampleFiles) {
            JsonNode root = JsonUtil.MAPPER.readTree(Files.readString(file));
            String position = root.path("position").asText();
            String headerCategory = root.path("categorySlug").asText();
            JsonNode questions = root.path("questions");
            assertThat(root.path("schemaVersion").asText()).isEqualTo("2.0");
            assertThat(SEED_CATEGORIES.get(position)).as("文件分类在 seed 树内: " + file)
                    .contains(headerCategory);
            for (int i = 0; i < questions.size(); i++) {
                ParsedQuestion item = bind(questions.get(i), i + 1, position, headerCategory);
                QcContext ctx = contextFor(item);
                QcVerdict verdict = ENGINE.check(item, ctx);
                if (verdict.blocked()) {
                    failures.add(file.getFileName() + " #" + (i + 1) + " → "
                            + verdict.blockings().get(0).errorCode() + " "
                            + verdict.blockings().get(0).message());
                }
            }
        }
        assertThat(failures).as("样例全量机检零阻断").isEmpty();
    }

    /** 与 ImportService.bindItem 同构的最小绑定（样例夹具均受控，无需未知键分支）。 */
    private static ParsedQuestion bind(JsonNode node, int line, String position, String category) {
        List<ParsedQuestion.FollowUp> followUps = new ArrayList<>();
        for (JsonNode fu : node.path("followUps")) {
            followUps.add(new ParsedQuestion.FollowUp(fu.path("question").asText(),
                    fu.path("hint").isTextual() ? fu.path("hint").asText() : null));
        }
        List<String> related = new ArrayList<>();
        node.path("relatedKnowledge").forEach(v -> related.add(v.asText()));
        List<String> tags = new ArrayList<>();
        node.path("tags").forEach(v -> tags.add(v.asText()));
        List<String> enterprise = new ArrayList<>();
        node.path("enterpriseTags").forEach(v -> enterprise.add(v.asText()));
        return new ParsedQuestion(line, position, category,
                node.path("knowledgeSlug").isTextual() ? node.path("knowledgeSlug").asText() : null,
                node.path("title").asText(),
                node.path("stem").isTextual() ? node.path("stem").asText() : null,
                node.path("quickAnswer").asText(),
                node.path("deepAnalysis").asText(),
                node.path("caseStudy").isTextual() ? node.path("caseStudy").asText() : null,
                node.path("codeExample").isTextual() ? node.path("codeExample").asText() : null,
                node.path("pitfalls").isTextual() ? node.path("pitfalls").asText() : null,
                followUps,
                node.path("versionDiff").isTextual() ? node.path("versionDiff").asText() : null,
                related.isEmpty() ? null : related,
                node.path("difficulty").asInt(),
                node.path("frequency").asInt(),
                tags.isEmpty() ? null : tags,
                enterprise.isEmpty() ? null : enterprise);
    }

    private static QcContext contextFor(ParsedQuestion item) {
        Set<String> tree = SEED_TREE.getOrDefault(item.position(), Set.of());
        List<String> missingRelated = new ArrayList<>();
        if (item.relatedKnowledge() != null) {
            for (String slug : item.relatedKnowledge()) {
                if (!tree.contains(slug)) {
                    missingRelated.add(slug);
                }
            }
        }
        Set<String> missingEnterprise = new HashSet<>();
        if (item.enterpriseTags() != null) {
            for (String name : item.enterpriseTags()) {
                if (!SEED_ENTERPRISE_TAGS.getOrDefault(item.position(), Set.of()).contains(name)) {
                    missingEnterprise.add(name);
                }
            }
        }
        Set<String> whitelist = "java".equals(item.position()) ? JAVA_WHITELIST
                : "frontend".equals(item.position()) ? FRONTEND_WHITELIST : Set.of();
        return new QcContext(item.position(), true,
                "java".equals(item.position()) ? 500 : 300, true,
                item.knowledgeSlug() == null || tree.contains(item.knowledgeSlug()),
                missingRelated, missingEnterprise, whitelist, Set.of(), null);
    }

    /** 样例的知识点/企业标签必须全部登记在 seed（R10/R11 的 IT 前置可达性）。 */
    @Test
    void all_sample_slugs_and_tags_should_exist_in_seed_fixture() throws IOException {
        List<String> failures = new ArrayList<>();
        for (Path file : sampleFiles) {
            JsonNode root = JsonUtil.MAPPER.readTree(Files.readString(file));
            String position = root.path("position").asText();
            for (JsonNode q : root.path("questions")) {
                String know = q.path("knowledgeSlug").asText(null);
                if (know != null && !SEED_TREE.getOrDefault(position, Set.of()).contains(know)) {
                    failures.add(file.getFileName() + " knowledgeSlug 未入 seed: " + know);
                }
                for (JsonNode r : q.path("relatedKnowledge")) {
                    if (!SEED_TREE.getOrDefault(position, Set.of()).contains(r.asText())) {
                        failures.add(file.getFileName() + " relatedKnowledge 未入 seed: " + r.asText());
                    }
                }
                for (JsonNode t : q.path("enterpriseTags")) {
                    if (!SEED_ENTERPRISE_TAGS.getOrDefault(position, Set.of()).contains(t.asText())) {
                        failures.add(file.getFileName() + " enterpriseTag 未入 seed: " + t.asText());
                    }
                }
            }
        }
        assertThat(failures).isEmpty();
    }

    /** 汇总输出样例规模（供验收记录引用；Map 仅用于稳定遍历顺序）。 */
    @Test
    void sample_scale_report() throws IOException {
        Map<String, Integer> perFile = new HashMap<>();
        for (Path file : sampleFiles) {
            JsonNode root = JsonUtil.MAPPER.readTree(Files.readString(file));
            perFile.put(file.getFileName().toString(), root.path("questions").size());
        }
        assertThat(perFile.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(sampleCount);
    }
}
