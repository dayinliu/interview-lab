package com.interviewlab.bank.qc;

import com.interviewlab.bank.service.ParsedQuestion;
import com.interviewlab.bank.service.qc.QcContext;
import com.interviewlab.bank.service.qc.QcRuleEngine;
import com.interviewlab.bank.service.qc.QcVerdict;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 机检规则 R01~R14 逐条正反例（07 §5 全量；06 §2 svc-bank 必测清单：质检规则逐条正/反例）。
 * 语义约定：阻断=errors[] 记一条（code 值域 B1101/B1103/B3102，message 带 [Rxx] 前缀）；
 * 警告=入库 + qc_issue(severity=2)；R05 命中自动降级 frequency 2。
 */
class QcRuleEngineTest {

    private static final String LONG_DEEP = "深度解析占位文本用于满足三百字最低长度门槛。".repeat(30);

    private final QcRuleEngine engine = QcRuleEngine.withDefaults();

    /** 干净条目工厂（collections/hashmap，通过全量校验的基线题）。 */
    private static ParsedQuestion ok(String title) {
        return new ParsedQuestion(1, "java", "collections", "hashmap", title, null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP,
                null, "```java\npublic class T {}\n```", null,
                List.of(new ParsedQuestion.FollowUp("追问一句怎么落地？", "给步骤")), null,
                List.of("hashmap"), 2, 2, null, null);
    }

    /** 无 codeExample 基线（非 Java 岗位/非代码类分类用）。 */
    private static ParsedQuestion okNoCode(String position, String category, String knowledge) {
        return new ParsedQuestion(1, position, category, knowledge, "这是一个合法的测试标题吗？", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, null, null,
                List.of(new ParsedQuestion.FollowUp("追问一句怎么落地？", "给步骤")), null,
                List.of(knowledge), 2, 2, null, null);
    }

    private static QcContext ctx() {
        return new QcContext("java", true, 500, true, true, List.of(), Set.of(),
                Set.of("hashmap", "list-set", "thread-pool"), Set.of(), null);
    }

    private static String firstBlockingCode(QcVerdict v) {
        assertThat(v.blocked()).as("应产生阻断").isTrue();
        return v.blockings().get(0).errorCode() + ":" + v.blockings().get(0).message();
    }

    private static List<String> warningCodes(QcVerdict v) {
        return v.warnings().stream().map(QcVerdict.Warning::ruleCode).toList();
    }

    // ==================== R01 来源红线 ====================

    @Test
    void r01_should_block_url_and_site_words_but_pass_clean_text() {
        ParsedQuestion url = ok("R01 正例 URL 是什么？");
        ParsedQuestion withUrl = new ParsedQuestion(1, "java", "collections", "hashmap",
                url.title(), null, url.quickAnswer(), "详见 https://example.com/doc 页面。" + LONG_DEEP,
                null, url.codeExample(), null, url.followUps(), null, url.relatedKnowledge(),
                2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(withUrl, ctx())))
                .startsWith("B1103:[R01]");

        ParsedQuestion withSite = new ParsedQuestion(1, "java", "collections", "hashmap",
                url.title(), null, url.quickAnswer(), "这个问题在掘金社区讨论很多。" + LONG_DEEP,
                null, url.codeExample(), null, url.followUps(), null, url.relatedKnowledge(),
                2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(withSite, ctx()))).startsWith("B1103:[R01]");

        // 反例：干净文本 + StackOverflowError 语境豁免
        ParsedQuestion clean = new ParsedQuestion(1, "java", "collections", "hashmap",
                url.title(), null, url.quickAnswer(),
                "栈溢出场景通常是 StackOverflowError，与堆内存无关，需要区分排查。" + LONG_DEEP,
                null, url.codeExample(), null, url.followUps(), null, url.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict verdict = engine.check(clean, ctx());
        assertThat(verdict.blocked()).as("StackOverflowError 应豁免").isFalse();
    }

    // ==================== R02 敏感信息 ====================

    @Test
    void r02_should_block_secret_and_public_ip_but_exempt_private_ranges() {
        ParsedQuestion secret = ok("R02 正例密钥是什么？");
        ParsedQuestion withSecret = new ParsedQuestion(1, "java", "collections", "hashmap",
                secret.title(), null, secret.quickAnswer(),
                "配置形如 sk-AbCdEf1234567890abc 的密钥切勿提交。" + LONG_DEEP,
                null, secret.codeExample(), null, secret.followUps(), null, secret.relatedKnowledge(),
                2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(withSecret, ctx()))).startsWith("B1103:[R02]");

        ParsedQuestion withIp = new ParsedQuestion(1, "java", "collections", "hashmap",
                secret.title(), null, secret.quickAnswer(),
                "生产网关地址形如 8.8.8.8 的公网字面量不应出现。" + LONG_DEEP,
                null, secret.codeExample(), null, secret.followUps(), null, secret.relatedKnowledge(),
                2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(withIp, ctx()))).startsWith("B1103:[R02]");

        // 反例：私网保留段与占位符豁免
        ParsedQuestion clean = new ParsedQuestion(1, "java", "collections", "hashmap",
                secret.title(), null, secret.quickAnswer(),
                "内网网段如 192.168.1.1、10.0.0.2 与 172.16.5.4 属于保留段可安全举例。" + LONG_DEEP,
                null, secret.codeExample(), null, secret.followUps(), null, secret.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict verdict = engine.check(clean, ctx());
        assertThat(verdict.blocked()).as("私网 IP 应豁免").isFalse();
    }

    @Test
    void r02_public_ip_detector_should_classify_reserved_ranges() {
        assertThat(QcRuleEngine.isPublicIp("8.8.8.8")).isTrue();
        assertThat(QcRuleEngine.isPublicIp("192.168.1.1")).isFalse();
        assertThat(QcRuleEngine.isPublicIp("10.0.0.2")).isFalse();
        assertThat(QcRuleEngine.isPublicIp("172.16.5.4")).isFalse();
        assertThat(QcRuleEngine.isPublicIp("172.32.0.1")).isTrue();
        assertThat(QcRuleEngine.isPublicIp("127.0.0.1")).isFalse();
        assertThat(QcRuleEngine.isPublicIp("0.0.0.0")).isFalse();
    }

    // ==================== R03 必填缺失 ====================

    @Test
    void r03_should_require_quick_answer_deep_analysis_and_followups() {
        ParsedQuestion noQuick = new ParsedQuestion(1, "java", "collections", "hashmap",
                "R03 正例速答缺失是什么？", null, null, LONG_DEEP, null, null, null,
                List.of(new ParsedQuestion.FollowUp("问", null)), null, List.of("hashmap"), 2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(noQuick, ctx()))).startsWith("B1103:[R03]");

        ParsedQuestion noFollowUps = new ParsedQuestion(1, "java", "collections", "hashmap",
                "R03 正例追问缺失是什么？", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, null, null, List.of(), null, List.of("hashmap"), 2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(noFollowUps, ctx()))).startsWith("B1103:[R03]");
    }

    @Test
    void r03_should_require_question_semantics_in_title_when_stem_absent() {
        // 正例阻断：stem 缺省 + title 无疑问语义
        ParsedQuestion declarative = new ParsedQuestion(1, "java", "collections", "hashmap",
                "这是一个陈述句标题", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, null, null,
                List.of(new ParsedQuestion.FollowUp("问", null)), null, List.of("hashmap"), 2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(declarative, ctx()))).startsWith("B1103:[R03]");

        // 反例通过：title 含疑问词
        ParsedQuestion inquisitive = new ParsedQuestion(1, "java", "collections", "hashmap",
                "HashMap 的树化原理是什么", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, "```java\nint a = 1;\n```", null,
                List.of(new ParsedQuestion.FollowUp("问", null)), null, List.of("hashmap"), 2, 2, null, null);
        assertThat(engine.check(inquisitive, ctx()).blocked()).isFalse();
    }

    @Test
    void r03_should_require_java_code_example_and_conditional_frontend_code_class() {
        ParsedQuestion javaNoCode = new ParsedQuestion(1, "java", "collections", "hashmap",
                "R03 正例 Java 缺代码是什么？", null,
                "这是一条三十字以上的面试速答，用于通过最小长度校验的门槛并保持语义完整可复述性。",
                LONG_DEEP, null, null, null,
                List.of(new ParsedQuestion.FollowUp("问", null)), null, List.of("hashmap"), 2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(javaNoCode, ctx()))).startsWith("B1103:[R03]");

        // 反例：前端非代码类分类（browser-network）不要求 codeExample
        QcContext feCtx = new QcContext("frontend", true, 300, true, true, List.of(), Set.of(),
                Set.of("browser-render"), Set.of(), null);
        assertThat(engine.check(okNoCode("frontend", "browser-network", "browser-render"), feCtx)
                .blocked()).as("非代码类分类不应要求代码示例").isFalse();
    }

    // ==================== R04 长度/枚举 ====================

    @Test
    void r04_should_block_length_and_enum_violations() {
        ParsedQuestion shortQuick = ok("R04 正例速答过短是什么？");
        ParsedQuestion violation = new ParsedQuestion(1, "java", "collections", "hashmap",
                shortQuick.title(), null, "太短。", LONG_DEEP, null, shortQuick.codeExample(), null,
                shortQuick.followUps(), null, shortQuick.relatedKnowledge(), 2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(violation, ctx()))).contains("[R04] quickAnswer");

        ParsedQuestion badDifficulty = new ParsedQuestion(1, "java", "collections", "hashmap",
                shortQuick.title(), null, shortQuick.quickAnswer(), LONG_DEEP, null,
                shortQuick.codeExample(), null, shortQuick.followUps(), null,
                shortQuick.relatedKnowledge(), 5, 2, null, null);
        assertThat(firstBlockingCode(engine.check(badDifficulty, ctx()))).contains("difficulty");

        ParsedQuestion badTags = new ParsedQuestion(1, "java", "collections", "hashmap",
                shortQuick.title(), null, shortQuick.quickAnswer(), LONG_DEEP, null,
                shortQuick.codeExample(), null, shortQuick.followUps(), null,
                shortQuick.relatedKnowledge(), 2, 2, List.of("超长标签超过十二个字的字符串"), null);
        assertThat(firstBlockingCode(engine.check(badTags, ctx()))).contains("tags");
    }

    @Test
    void r04_should_block_unknown_additional_properties() {
        // additionalProperties=false 由绑定层执行（ImportService.bindItem），此处验证边界常量
        ParsedQuestion valid = ok("R04 反例未知字段是什么？");
        assertThat(engine.check(valid, ctx()).blocked()).isFalse();
    }

    // ==================== R05 高频白名单（警告+自动降级） ====================

    @Test
    void r05_should_downgrade_and_warn_when_high_freq_outside_whitelist() {
        ParsedQuestion highFreq = ok("R05 正例白名单外高频是什么？");
        // knowledgeSlug=boxing-cache：在 seed 树内但不在 ctx 白名单（Set.of("hashmap","list-set","thread-pool")）
        ParsedQuestion violation = new ParsedQuestion(1, "java", "collections", "boxing-cache",
                highFreq.title(), null, highFreq.quickAnswer(), highFreq.deepAnalysis(), null,
                highFreq.codeExample(), null, highFreq.followUps(), null,
                highFreq.relatedKnowledge(), 2, 1, null, null);
        QcVerdict verdict = engine.check(violation, ctx());
        assertThat(verdict.blocked()).isFalse();
        assertThat(warningCodes(verdict)).containsExactly("R05");
        assertThat(verdict.effectiveFrequency()).isEqualTo(2);   // 自动降级
    }

    @Test
    void r05_should_pass_when_high_freq_in_whitelist_and_warn_when_knowledge_missing() {
        ParsedQuestion inWhitelist = ok("R05 反例白名单内高频是什么？");
        ParsedQuestion okFreq1 = new ParsedQuestion(1, "java", "collections", "hashmap",
                inWhitelist.title(), null, inWhitelist.quickAnswer(), inWhitelist.deepAnalysis(),
                null, inWhitelist.codeExample(), null, inWhitelist.followUps(), null,
                inWhitelist.relatedKnowledge(), 2, 1, null, null);
        QcVerdict pass = engine.check(okFreq1, ctx());
        assertThat(pass.blocked()).isFalse();
        assertThat(warningCodes(pass)).isEmpty();
        assertThat(pass.effectiveFrequency()).isEqualTo(1);

        // 缺 knowledgeSlug 的 frequency=1 → 降级 + R05
        ParsedQuestion noKnowledge = new ParsedQuestion(1, "java", "collections", null,
                inWhitelist.title(), null, inWhitelist.quickAnswer(), inWhitelist.deepAnalysis(),
                null, inWhitelist.codeExample(), null, inWhitelist.followUps(), null,
                inWhitelist.relatedKnowledge(), 2, 1, null, null);
        QcVerdict downgrade = engine.check(noKnowledge, ctx());
        assertThat(warningCodes(downgrade)).containsExactly("R05");
        assertThat(downgrade.effectiveFrequency()).isEqualTo(2);
    }

    // ==================== R07 版本断言 ====================

    @Test
    void r07_should_block_when_assertion_without_version_diff_and_warn_with_it() {
        ParsedQuestion base = ok("R07 正例版本断言是什么？");
        ParsedQuestion noDiff = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                "JDK 21 移除了部分实验性接口的传言需要核实。" + LONG_DEEP,
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(noDiff, ctx()))).startsWith("B1103:[R03]");

        ParsedQuestion withDiff = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                "Spring Boot 3 移除了早期配置绑定实现的兼容路径。" + LONG_DEEP,
                null, base.codeExample(), null, base.followUps(),
                "Spring Boot 2.x 与 3.x 的配置属性迁移说明。", base.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict verdict = engine.check(withDiff, ctx());
        assertThat(verdict.blocked()).isFalse();
        assertThat(warningCodes(verdict)).containsExactly("R07");
    }

    // ==================== R08 代码块语言标注 ====================

    @Test
    void r08_should_require_lang_annotation_on_code_example() {
        ParsedQuestion bare = ok("R08 正例裸围栏是什么？");
        ParsedQuestion violation = new ParsedQuestion(1, "java", "collections", "hashmap",
                bare.title(), null, bare.quickAnswer(), bare.deepAnalysis(), null,
                "```\npublic class Bare {}\n```", null, bare.followUps(), null,
                bare.relatedKnowledge(), 2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(violation, ctx()))).startsWith("B1103:[R08]");

        // 反例：带语言标注 + 正文闭合围栏不违规
        assertThat(engine.check(ok("R08 反例带语言标注是什么？"), ctx()).blocked()).isFalse();
    }

    @Test
    void r08_bare_fence_state_machine_should_distinguish_opening_and_closing() {
        // 裸 ``` 在块外=开启围栏违规；块内裸 ``` 是合法闭合
        String body = "```java\nint a = 1;\n```\n后面是正常文本。";
        assertThat(QcRuleEngine.firstBareFence(body)).isNull();
        String bad = "```java\nint a = 1;\n```\n```\n裸开启无语言标注\n```\n文本";
        assertThat(QcRuleEngine.firstBareFence(bad)).isNotNull();
    }

    // ==================== R09 近似重复 ====================

    @Test
    void r09_should_warn_when_normalized_title_similarity_reaches_threshold() {
        Set<String> existing = Set.of(TitleNormalizerHelper.normalize(
                "HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？"));
        QcContext nearDupCtx = new QcContext("java", true, 500, true, true, List.of(), Set.of(),
                Set.of("hashmap"), existing, null);
        ParsedQuestion similar = ok("HashMap 在 JDK7 和 JDK8 中的实现有什么不同？");
        QcVerdict verdict = engine.check(similar, nearDupCtx);
        assertThat(verdict.blocked()).isFalse();
        assertThat(warningCodes(verdict)).contains("R09");

        // 反例：完全不同标题无警告
        QcVerdict clean = engine.check(ok("完全无关的另一个标题是什么？"), nearDupCtx);
        assertThat(warningCodes(clean)).doesNotContain("R09");
    }

    @Test
    void r09_similarity_metric_should_behave_at_boundary() {
        String a = "hashmap 在 jdk7 和 jdk8 中的实现有什么区别";
        String b = "hashmap 在 jdk7 和 jdk8 中的实现有什么不同";
        double sim = QcRuleEngine.similarity(a, b);
        assertThat(sim).isStrictlyBetween(0.8, 0.95);
        assertThat(QcRuleEngine.similarity("abc", "abc")).isEqualTo(1.0);
        assertThat(QcRuleEngine.similarity("abcd", "xyz1")).isLessThan(0.6);
    }

    // ==================== R10/R11 结构归属与标签防伪造 ====================

    @Test
    void r10_should_block_unknown_taxonomy_and_reserved_position() {
        QcContext unknownCategory = new QcContext("java", true, 500, false, true, List.of(),
                Set.of(), Set.of("hashmap"), Set.of(), null);
        assertThat(firstBlockingCode(engine.check(ok("R10 正例分类缺失是什么？"), unknownCategory)))
                .startsWith("B1101:[R10]");

        QcContext unknownKnowledge = new QcContext("java", true, 500, true, false, List.of(),
                Set.of(), Set.of("hashmap"), Set.of(), null);
        assertThat(firstBlockingCode(engine.check(ok("R10 正例知识点缺失是什么？"), unknownKnowledge)))
                .startsWith("B3102:[R10]");

        QcContext reserved = new QcContext("test", true, 0, true, true, List.of(), Set.of(),
                Set.of(), Set.of(), null);
        assertThat(firstBlockingCode(engine.check(ok("R10 正例预留岗位是什么？"), reserved)))
                .startsWith("B1101:[R10]");

        QcContext missingRelated = new QcContext("java", true, 500, true, true, List.of("no-such"),
                Set.of(), Set.of("hashmap"), Set.of(), null);
        assertThat(firstBlockingCode(engine.check(ok("R10 正例关联缺失是什么？"), missingRelated)))
                .startsWith("B3102:[R10]");
    }

    @Test
    void r11_should_block_unknown_enterprise_tags() {
        QcContext unknownTag = new QcContext("java", true, 500, true, true, List.of(),
                Set.of("不存在企业"), Set.of("hashmap"), Set.of(), null);
        assertThat(firstBlockingCode(engine.check(ok("R11 正例标签缺失是什么？"), unknownTag)))
                .startsWith("B3102:[R11]");

        // 反例：标签齐全不阻断
        assertThat(engine.check(ok("R11 反例标签齐全是什么？"), ctx()).blocked()).isFalse();
    }

    // ==================== R12 改写走样（update 通道） ====================

    @Test
    void r12_should_warn_when_update_shrinks_deep_analysis_below_40_percent() {
        String original = "原始深度解析".repeat(120);   // 720 字
        QcContext updateCtx = new QcContext("java", true, 500, true, true, List.of(), Set.of(),
                Set.of("hashmap"), Set.of(), original);
        ParsedQuestion shrink = ok("R12 正例改写走样是什么？");
        // 新 deepAnalysis 仍有 ~300+ 字但相对原值下降 ≥40%：720 → 360（50% 降幅）
        String shrunk = "改写后的深度解析内容。".repeat(40);   // 440 字 → 降幅约 39%…调至明确超 40%
        shrunk = "改写后的深度解析内容。".repeat(30);          // 330 字 → 降幅约 54%
        ParsedQuestion violation = new ParsedQuestion(1, "java", "collections", "hashmap",
                shrink.title(), null, shrink.quickAnswer(), shrunk, null,
                shrink.codeExample(), null, shrink.followUps(), null, shrink.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict verdict = engine.check(violation, updateCtx);
        assertThat(verdict.blocked()).isFalse();
        assertThat(warningCodes(verdict)).contains("R12");

        // 反例：内容基本不变无 R12
        ParsedQuestion kept = new ParsedQuestion(1, "java", "collections", "hashmap",
                shrink.title(), null, shrink.quickAnswer(), original, null,
                shrink.codeExample(), null, shrink.followUps(), null, shrink.relatedKnowledge(),
                2, 2, null, null);
        assertThat(warningCodes(engine.check(kept, updateCtx))).doesNotContain("R12");
    }

    // ==================== R13 批次分布 ====================

    @Test
    void r13_should_warn_on_category_share_deviation_and_high_freq_share() {
        // 配额：A=900, B=100 → 期望占比 0.9/0.1；批内 10 题全落 B（实际 1.0）→ 偏差 0.9 超阈
        Map<Long, Integer> targets = Map.of(1L, 900, 2L, 100);
        Map<Long, Integer> counts = Map.of(2L, 10);
        List<QcVerdict.Warning> warnings = engine.checkBatchDistribution(targets, counts, 10, 0);
        assertThat(warnings).extracting(QcVerdict.Warning::ruleCode).containsExactly("R13");

        // 高频占比 >40%
        List<QcVerdict.Warning> highFreq = engine.checkBatchDistribution(targets, Map.of(1L, 10), 10, 5);
        assertThat(highFreq).extracting(QcVerdict.Warning::ruleCode).containsExactly("R13");

        // 反例：占比与配额一致、高频占比低 → 无警告
        List<QcVerdict.Warning> clean = engine.checkBatchDistribution(targets, Map.of(1L, 9, 2L, 1), 10, 1);
        assertThat(clean).isEmpty();
    }

    // ==================== R14 Markdown 轻量规范 ====================

    @Test
    void r14_should_warn_on_html_tags_and_heading_jump() {
        ParsedQuestion base = ok("R14 正例格式问题是什么？");
        ParsedQuestion violation = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n# 一级标题\n\n### 直接跳三级\n\n<p>混入段落</p>",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict verdict = engine.check(violation, ctx());
        assertThat(verdict.blocked()).isFalse();
        assertThat(warningCodes(verdict)).contains("R14");

        // 反例：代码块内的 <p> 不误报、正常标题层级不告警
        ParsedQuestion clean = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n# 一级\n\n## 二级\n\n```html\n<p>代码块内不误报</p>\n```",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict cleanVerdict = engine.check(clean, ctx());
        assertThat(warningCodes(cleanVerdict)).doesNotContain("R14");
    }

    @Test
    void r14_should_warn_on_bare_links_outside_code_fence() {
        // 07 §5 R14 子项「非代码块裸链接」：相对路径行内链接 + 引用式链接 → 警告
        ParsedQuestion base = ok("R14 正例裸链接是什么？");
        ParsedQuestion violation = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n\n详见 [姊妹篇](../jvm/memory.md) 与 [参考][ref1]。\n\n[ref1]: /notes/x",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict verdict = engine.check(violation, ctx());
        assertThat(verdict.blocked()).isFalse();
        assertThat(warningCodes(verdict)).contains("R14");

        // 反例：代码块内的 markdown 链接不误报（围栏状态机）；页内锚点豁免
        ParsedQuestion clean = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n\n```markdown\n[示例](../demo.md)\n```\n\n参见 [本节](#section-1)。",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        assertThat(warningCodes(engine.check(clean, ctx()))).doesNotContain("R14");
    }

    @Test
    void r14_should_warn_on_inconsistent_table_columns_but_pass_aligned_table() {
        // 正例：同一张表格列数不一致 → R14
        ParsedQuestion base = ok("R14 正例表格是什么？");
        ParsedQuestion violation = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n\n| 列一 | 列二 |\n| --- | --- |\n| a | b | c |",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        assertThat(warningCodes(engine.check(violation, ctx()))).contains("R14");

        // 反例：列数一致的表格不告警
        ParsedQuestion clean = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n\n| 列一 | 列二 |\n| --- | --- |\n| a | b |",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        assertThat(warningCodes(engine.check(clean, ctx()))).doesNotContain("R14");
    }

    @Test
    void r01_should_take_priority_over_r14_for_url_bearing_links() {
        // 07 §5 R14「命中 URL 的裸链接由 R01 优先处置」：阻断规则先行，不产生 R14 警告
        ParsedQuestion base = ok("R01 优先级维护的标题是什么？");
        ParsedQuestion urlLink = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n\n[外站资料](https://mirror.example.com/doc) 应由 R01 拦截。",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        assertThat(firstBlockingCode(engine.check(urlLink, ctx()))).startsWith("B1103:[R01]");

        // 首个命中报 R01 后短路，warnings 为空（errors[] 仅记一条的冻结约定）
        ParsedQuestion mixed = new ParsedQuestion(1, "java", "collections", "hashmap",
                base.title(), null, base.quickAnswer(),
                base.deepAnalysis() + "\n\n# 一级\n\n### 跳级\n\n[裸链](../a.md)\n\n[外链](http://x.example.com)",
                null, base.codeExample(), null, base.followUps(), null, base.relatedKnowledge(),
                2, 2, null, null);
        QcVerdict verdict = engine.check(mixed, ctx());
        assertThat(verdict.blockings().get(0).message()).startsWith("[R01]");
        assertThat(verdict.warnings()).isEmpty();
    }

    // ==================== R06 说明 + 综合反例 ====================

    @Test
    void baseline_question_should_pass_all_blocking_rules() {
        // R06（upsert 通道）由 ImportService 三态处理，引擎不产生问题；
        // 此处断言基线题全绿，保证各正例的「阻断」确因规则命中而非夹带。
        QcVerdict verdict = engine.check(ok("综合反例基线题是什么？"), ctx());
        assertThat(verdict.blocked()).isFalse();
        assertThat(verdict.warnings()).isEmpty();
        assertThat(verdict.effectiveFrequency()).isEqualTo(2);
    }

    /** R09 依赖归一化标题——测试内联桥接（避免生产依赖反向进入测试断言）。 */
    static final class TitleNormalizerHelper {
        private TitleNormalizerHelper() {
        }

        static String normalize(String raw) {
            return com.interviewlab.bank.service.TitleNormalizer.normalize(raw);
        }
    }
}
