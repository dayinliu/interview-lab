package com.interviewlab.bank.service.qc;

import com.interviewlab.bank.config.BankServiceProperties;
import com.interviewlab.bank.service.ParsedQuestion;
import com.interviewlab.bank.service.QuestionKeys;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 题库机检规则引擎（07 §5 R01~R14 全量，冻结语义）：
 *
 * <table border="1">
 *   <tr><th>规则</th><th>级别</th><th>说明</th></tr>
 *   <tr><td>R01</td><td>阻断 B1103</td><td>来源红线：URL / 站点名词表（StackOverflowError 豁免）</td></tr>
 *   <tr><td>R02</td><td>阻断 B1103</td><td>敏感信息：密钥形态 / 公网 IP 字面量（私网保留段豁免）</td></tr>
 *   <tr><td>R03</td><td>阻断 B1103</td><td>必填缺失：岗位/分类必填矩阵；stem 缺省时 title 须含疑问语义；R07 命中缺 versionDiff</td></tr>
 *   <tr><td>R04</td><td>阻断 B1103</td><td>长度/枚举/类型越界（07 §2 Schema 全量口径）</td></tr>
 *   <tr><td>R05</td><td>警告（自动降级）</td><td>frequency=1 不在白名单 → 降级 2 入库 + qc_issue</td></tr>
 *   <tr><td>R06</td><td>通道</td><td>biz_key upsert 三态（ImportService 处理，不产生问题）</td></tr>
 *   <tr><td>R07</td><td>警告</td><td>版本断言命中 → 必须有非空 versionDiff（否则并入 R03 阻断）+ 人工复核 qc_issue</td></tr>
 *   <tr><td>R08</td><td>阻断 B1103</td><td>代码块语言标注：codeExample 以 ```lang 开头；其余字段围栏同样带语言标注</td></tr>
 *   <tr><td>R09</td><td>警告</td><td>近似重复：同岗位归一化标题编辑距离相似度 ≥0.85</td></tr>
 *   <tr><td>R10</td><td>阻断 B1101/B3102</td><td>结构归属：分类/知识点/关联 slug 须存在于岗位知识树；预留岗位禁导</td></tr>
 *   <tr><td>R11</td><td>阻断 B3102</td><td>企业标签防伪造：必须存在于 tag 表（type=enterprise、同岗位）</td></tr>
 *   <tr><td>R12</td><td>警告</td><td>改写走样（update 通道）：deepAnalysis 归一化字数 &lt;300 或较原值下降 ≥40%</td></tr>
 *   <tr><td>R13</td><td>批次警告</td><td>分布校验：分类占比偏差 &gt;±10% 或 frequency=1 占比 &gt;40%（批次级 qc_issue）</td></tr>
 *   <tr><td>R14</td><td>警告</td><td>Markdown 轻量规范：标题层级跳跃/表格列数不一致/非代码块裸链接/混入 HTML 标签</td></tr>
 * </table>
 *
 * <p>阻断只报首个命中（07 §5「errors[] 记一条」）；警告可累积。规则引擎无 DB 依赖
 * （存在性判定由调用方经 {@link QcContext} 注入），全量正反例可在 L1 覆盖。</p>
 */
@Component
public class QcRuleEngine {

    // ===== 07 §2 Schema 长度红线（R04 口径） =====
    static final int TITLE_MAX = 200;
    static final int STEM_MAX = 2000;
    static final int QUICK_MIN = 30;
    static final int QUICK_MAX = 200;
    static final int DEEP_MIN = 300;
    static final int CASE_MAX = 1500;
    static final int CODE_MAX = 4000;
    static final int PITFALLS_MAX = 800;
    static final int FOLLOWUPS_MIN = 1;
    static final int FOLLOWUPS_MAX = 5;
    static final int FOLLOWUP_QUESTION_MAX = 200;
    static final int FOLLOWUP_HINT_MAX = 300;
    static final int VERSION_MAX = 600;
    static final int RELATED_MAX = 5;
    static final int TAGS_MAX = 5;
    static final int TAG_LEN_MAX = 12;
    static final int ENTERPRISE_TAGS_MAX = 4;

    /** R03/R04 条件必填：前端代码类五分类（07 §2.3）。 */
    public static final Set<String> FRONTEND_CODE_CATEGORIES =
            Set.of("html-css", "js-core", "typescript", "vue3", "coding");

    /** R03 疑问语义词表（stem 缺省时 title 须含 ？/? 或疑问词，07 §5 R03 细则）。 */
    private static final List<String> QUESTION_WORDS = List.of(
            "什么", "如何", "为什么", "区别", "原理", "实现", "场景", "流程", "怎样",
            "哪些", "怎么", "多少", "是否", "谈谈", "说说", "描述", "介绍", "举例", "写出", "手写");

    /** R01 URL 模式。 */
    private static final Pattern URL_PATTERN = Pattern.compile("https?://|www\\.", Pattern.CASE_INSENSITIVE);

    /** R02 密钥形态（07 §5 / §9 同构，password= 非占位真值、Bearer 长令牌）。 */
    private static final Pattern SECRET_PATTERN = Pattern.compile(
            "AKIA[0-9A-Z]{16}"
                    + "|sk-[A-Za-z0-9]{16,}"
                    + "|-----BEGIN [A-Z ]*PRIVATE KEY"
                    + "|password\\s*=\\s*[^$\\s<（]"
                    + "|Bearer\\s+[A-Za-z0-9._-]{20,}",
            Pattern.CASE_INSENSITIVE);

    /** R02 公网 IP 候选（私网保留段在代码内豁免：10/127/0.0.0.0/192.168/172.16~31）。 */
    private static final Pattern IP_PATTERN = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");

    /** R01 站点名词表默认值（07 §9 同构，配置化可维护；Stack Overflow 走专用负向先行）。 */
    public static final List<String> DEFAULT_SITE_WORDS = List.of(
            "掘金", "CSDN", "博客园", "知乎", "简书", "segmentfault", "infoq",
            "面试鸭", "牛客", "小林coding", "JavaGuide", "LeetCode", "力扣");

    /** R07 版本断言前缀词表默认值（07 §5「词表配置化」）。 */
    public static final List<String> DEFAULT_VERSION_ASSERT_WORDS = List.of(
            "JDK", "Java", "Spring Boot", "Vue", "Node", "React", "TypeScript");

    /** R08 围栏语言标注：``` 后必须紧跟字母数字语言标注。 */
    private static final Pattern FENCE_PATTERN = Pattern.compile("```([A-Za-z0-9]*)");

    /** R14 HTML 标签（受控标签名单，防 List<String> 泛型误报）。 */
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile(
            "<(/?)(div|span|p|br|img|a|b|i|u|s|ul|ol|li|table|thead|tbody|tr|td|th"
                    + "|h[1-6]|script|style|font|section|em|strong|code|pre|blockquote|input|button)(\\s[^>]*)?/?>",
            Pattern.CASE_INSENSITIVE);

    /**
     * R14 非代码块裸链接：markdown 行内链接 {@code [text](target)} / 引用式 {@code [text][ref]}。
     * 含 http(s)://、www. 的目标由 R01 先行阻断（07 §5 R14「命中 URL 的裸链接由 R01 优先处置」），
     * 本规则只捕残余暴露面（相对路径 / 引用式等无协议链接）；页内锚点 {@code #…} 不算链接。
     */
    private static final Pattern BARE_LINK_PATTERN = Pattern.compile(
            "\\[[^\\]\\n]+\\]\\(([^)\\n]+)\\)|\\[[^\\]\\n]+\\]\\[[^\\]\\n]*\\]");

    /** R09 相似度阈值（07 §5）。 */
    static final double SIMILARITY_THRESHOLD = 0.85;

    /** R13 阈值：分类占比偏差 ±10%、高频占比 40%。 */
    static final double CATEGORY_SHARE_DEVIATION = 0.10;
    static final double HIGH_FREQ_SHARE_MAX = 0.40;

    private final List<Pattern> siteWordPatterns;
    private final Pattern versionAssertPattern;

    /** 生产装配：词表来自 BankServiceProperties（application.yml，配置化可维护）。 */
    public QcRuleEngine(BankServiceProperties properties) {
        List<String> words = properties.getQc().getSiteWords();
        if (words == null || words.isEmpty()) {
            words = DEFAULT_SITE_WORDS;
        }
        this.siteWordPatterns = words.stream()
                .map(w -> Pattern.compile(Pattern.quote(w), Pattern.CASE_INSENSITIVE))
                .collect(Collectors.toList());
        // Stack Overflow 特例：负向先行豁免 StackOverflowError 语境（validate-seeds.js 口径）
        this.siteWordPatterns.add(0, Pattern.compile("Stack\\s?Overflow(?!Error)", Pattern.CASE_INSENSITIVE));
        List<String> versionWords = properties.getQc().getVersionAssertWords();
        if (versionWords == null || versionWords.isEmpty()) {
            versionWords = DEFAULT_VERSION_ASSERT_WORDS;
        }
        // 逐段转义再以 \s? 连接（Pattern.quote 整体引用会把 \s? 变成字面量，"Spring Boot" 失效）
        String alternation = versionWords.stream()
                .map(w -> java.util.Arrays.stream(w.split(" "))
                        .map(Pattern::quote)
                        .collect(Collectors.joining("\\s?")))
                .collect(Collectors.joining("|"));
        this.versionAssertPattern = Pattern.compile(
                "(?:" + alternation + ")\\s?\\d[\\d.]*\\s*(移除|删除|废弃|弃用)");
    }

    /** L1 单测便利工厂：内置默认词表（与 application.yml 声明值同源）。 */
    public static QcRuleEngine withDefaults() {
        BankServiceProperties props = new BankServiceProperties();
        props.getQc().setSiteWords(new ArrayList<>(DEFAULT_SITE_WORDS));
        props.getQc().setVersionAssertWords(new ArrayList<>(DEFAULT_VERSION_ASSERT_WORDS));
        return new QcRuleEngine(props);
    }

    /**
     * 全量机检（阻断首个命中短路 → 警告累积）。
     * 调用顺序：R01 → R02 → R03 → R04 → R08 → R10 → R11（阻断）；R05 → R07 → R09 → R12 → R14（警告）。
     */
    public QcVerdict check(ParsedQuestion q, QcContext ctx) {
        // ===== 阻断（首个命中即返回，errors[] 记一条） =====
        String r01 = checkR01(q);
        if (r01 != null) {
            return block("B1103", "[R01] " + r01, q);
        }
        String r02 = checkR02(q);
        if (r02 != null) {
            return block("B1103", "[R02] " + r02, q);
        }
        String r03 = checkR03(q);
        if (r03 != null) {
            return block("B1103", "[R03] " + r03, q);
        }
        String r04 = checkR04(q, ctx);
        if (r04 != null) {
            return block("B1103", "[R04] " + r04, q);
        }
        String r08 = checkR08(q);
        if (r08 != null) {
            return block("B1103", "[R08] " + r08, q);
        }
        String r10 = checkR10(q, ctx);
        if (r10 != null) {
            int sep = r10.indexOf('|');
            return block(r10.substring(0, sep), "[R10] " + r10.substring(sep + 1), q);
        }
        String r11 = checkR11(q, ctx);
        if (r11 != null) {
            return block("B3102", "[R11] " + r11, q);
        }

        // ===== 警告（入库 + qc_issue） =====
        List<QcVerdict.Warning> warnings = new ArrayList<>();
        int effectiveFrequency = q.frequency();
        // R05 高频白名单（自动降级）
        if (effectiveFrequency == 1) {
            boolean inWhitelist = q.knowledgeSlug() != null
                    && ctx.highfreqWhitelist().contains(q.knowledgeSlug());
            if (!inWhitelist) {
                effectiveFrequency = 2;
                warnings.add(new QcVerdict.Warning("R05", jsonDetail("frequency=1 不在高频准入白名单，已自动降级为 2",
                        "knowledgeSlug", q.knowledgeSlug() == null ? "(缺省)" : q.knowledgeSlug())));
            }
        }
        // R07 版本断言（命中且有 versionDiff → 人工复核警告；缺 versionDiff 已在 R03 阻断）
        List<String> r07Hits = findVersionAssertions(q);
        if (!r07Hits.isEmpty() && hasText(q.versionDiff())) {
            warnings.add(new QcVerdict.Warning("R07", jsonListDetail("版本动作断言命中，须人工复核知识性内容", r07Hits)));
        }
        // R09 近似重复（同岗位归一化标题相似度）
        String normalized = q.normalizedTitle();
        String nearest = nearestTitle(normalized, ctx.existingNormalizedTitles());
        if (nearest != null) {
            warnings.add(new QcVerdict.Warning("R09", jsonDetail("与既有题归一化标题相似度 ≥0.85，请人工确认是否合并",
                    "similarTitle", nearest)));
        }
        // R12 改写走样（update 通道）
        if (ctx.isUpdateChannel()) {
            int newLen = normalizedTextLength(q.deepAnalysis());
            int oldLen = normalizedTextLength(ctx.existingDeepAnalysis());
            if (newLen < DEEP_MIN) {
                warnings.add(new QcVerdict.Warning("R12", jsonDetail("改写后深度解析归一化字数 <300",
                        "newLength", newLen)));
            } else if (oldLen > 0 && newLen <= oldLen * 0.6) {
                warnings.add(new QcVerdict.Warning("R12", jsonDetail("深度解析较原值下降 ≥40%",
                        "oldLength", oldLen, "newLength", newLen)));
            }
        }
        // R14 Markdown 轻量规范
        List<String> r14Hits = checkR14(q);
        if (!r14Hits.isEmpty()) {
            warnings.add(new QcVerdict.Warning("R14", jsonListDetail("Markdown 规范问题", r14Hits)));
        }
        return new QcVerdict(List.of(), List.copyOf(warnings), effectiveFrequency);
    }

    /** R13 批次分布校验（批次完成后调用；返回批次级警告 detail，空列表=通过）。 */
    public List<QcVerdict.Warning> checkBatchDistribution(Map<Long, Integer> categoryTargets,
                                                          Map<Long, Integer> batchCategoryCounts,
                                                          long batchTotal, long highFreqCount) {
        List<QcVerdict.Warning> warnings = new ArrayList<>();
        if (batchTotal <= 0) {
            return warnings;
        }
        long totalTarget = categoryTargets.values().stream().mapToLong(Integer::longValue).sum();
        if (totalTarget > 0) {
            for (Map.Entry<Long, Integer> e : batchCategoryCounts.entrySet()) {
                Integer target = categoryTargets.get(e.getKey());
                if (target == null || target <= 0) {
                    continue;
                }
                double actualShare = e.getValue() / (double) batchTotal;
                double expectedShare = target / (double) totalTarget;
                if (Math.abs(actualShare - expectedShare) > CATEGORY_SHARE_DEVIATION) {
                    warnings.add(new QcVerdict.Warning("R13", jsonDetail(
                            String.format("分类占比偏差 >±10%%（实际 %.0f%% / 配额期望 %.0f%%）",
                                    actualShare * 100, expectedShare * 100),
                            "categoryId", e.getKey())));
                }
            }
        }
        double highFreqShare = highFreqCount / (double) batchTotal;
        if (highFreqShare > HIGH_FREQ_SHARE_MAX) {
            warnings.add(new QcVerdict.Warning("R13", jsonDetail(
                    String.format("frequency=1 占比 %.0f%% > 40%%（高频标签失真风险）", highFreqShare * 100),
                    "highFreqCount", highFreqCount)));
        }
        return warnings;
    }

    // ==================== 阻断规则 ====================

    /** R01 来源红线：全部文本字段命中 URL / 站点名词表（StackOverflowError 豁免）。 */
    String checkR01(ParsedQuestion q) {
        for (String field : textFields(q)) {
            if (field == null) {
                continue;
            }
            if (URL_PATTERN.matcher(field).find()) {
                return "命中外部 URL（来源红线）";
            }
            for (Pattern word : siteWordPatterns) {
                if (word.matcher(field).find()) {
                    return "命中题库站点名词表（来源红线）";
                }
            }
        }
        return null;
    }

    /** R02 敏感信息：密钥形态 / 公网 IP 字面量。 */
    String checkR02(ParsedQuestion q) {
        for (String field : textFields(q)) {
            if (field == null) {
                continue;
            }
            if (SECRET_PATTERN.matcher(field).find()) {
                return "命中敏感信息（密钥/令牌形态）";
            }
            Matcher ip = IP_PATTERN.matcher(field);
            while (ip.find()) {
                if (isPublicIp(ip.group())) {
                    return "命中公网 IP 字面量";
                }
            }
        }
        return null;
    }

    /** 私网保留段豁免：10/127/0.0.0.0/192.168/172.16~31。 */
    public static boolean isPublicIp(String ip) {
        String[] parts = ip.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        int a = Integer.parseInt(parts[0]);
        int b = Integer.parseInt(parts[1]);
        if (a == 0 && b == 0 && Integer.parseInt(parts[2]) == 0 && Integer.parseInt(parts[3]) == 0) {
            return false;
        }
        if (a == 10 || a == 127 || a == 192 && b == 168) {
            return false;
        }
        return !(a == 172 && b >= 16 && b <= 31);
    }

    /** R03 必填缺失（岗位/分类必填矩阵 + stem 缺省疑问语义 + R07 条件 versionDiff）。 */
    String checkR03(ParsedQuestion q) {
        if (isBlank(q.title())) {
            return "title 必填";
        }
        if (isBlank(q.quickAnswer())) {
            return "quickAnswer 必填（面试速答）";
        }
        if (isBlank(q.deepAnalysis())) {
            return "deepAnalysis 必填（深度解析）";
        }
        if (q.followUps() == null || q.followUps().isEmpty()) {
            return "followUps 必填 ≥1 条（面试官追问）";
        }
        // stem 缺省 → title 即题干，须含疑问语义
        if (isBlank(q.stem()) && !hasQuestionSemantics(q.title())) {
            return "stem 缺省时 title 必须含疑问语义（？/? 或疑问词）";
        }
        // 岗位/分类条件必填：Java 全部必填 codeExample；前端代码类五分类必填
        if ("java".equals(q.position()) && isBlank(q.codeExample())) {
            return "codeExample 必填（Java 岗位）";
        }
        if ("frontend".equals(q.position()) && FRONTEND_CODE_CATEGORIES.contains(q.categorySlug())
                && isBlank(q.codeExample())) {
            return "codeExample 必填（前端代码类分类 " + q.categorySlug() + "）";
        }
        // R07 联动：版本断言命中且 versionDiff 缺失 → R03 拦截
        if (!findVersionAssertions(q).isEmpty() && !hasText(q.versionDiff())) {
            return "正文命中版本动作断言，必须填写非空 versionDiff";
        }
        return null;
    }

    /** 疑问语义：含 ？/? 或疑问词表任一词条。 */
    static boolean hasQuestionSemantics(String title) {
        if (title == null) {
            return false;
        }
        if (title.contains("？") || title.contains("?")) {
            return true;
        }
        return QUESTION_WORDS.stream().anyMatch(title::contains);
    }

    /**
     * R04 长度/枚举/类型越界（07 §2 Schema 全量口径）。
     * update 通道豁免：deepAnalysis &lt;300 由 R12 改写走样警告接管（07 §5 R12
     * 「Schema 拦截 insert，本规则针对改写后变短的 update 场景」）。
     */
    String checkR04(ParsedQuestion q, QcContext ctx) {
        if (q.title() != null && q.title().length() > TITLE_MAX) {
            return "title 超长（>" + TITLE_MAX + "）";
        }
        if (q.quickAnswer() != null
                && (q.quickAnswer().length() < QUICK_MIN || q.quickAnswer().length() > QUICK_MAX)) {
            return "quickAnswer 长度须 30~200 字，实际 " + q.quickAnswer().length();
        }
        if (q.deepAnalysis() != null && q.deepAnalysis().length() < DEEP_MIN && !ctx.isUpdateChannel()) {
            return "deepAnalysis 须 ≥300 字，实际 " + q.deepAnalysis().length();
        }
        if (q.stem() != null && q.stem().length() > STEM_MAX) {
            return "stem 超长（>" + STEM_MAX + "）";
        }
        if (q.caseStudy() != null && q.caseStudy().length() > CASE_MAX) {
            return "caseStudy 超长（>" + CASE_MAX + "）";
        }
        if (q.codeExample() != null && q.codeExample().length() > CODE_MAX) {
            return "codeExample 超长（>" + CODE_MAX + "）";
        }
        if (q.pitfalls() != null && q.pitfalls().length() > PITFALLS_MAX) {
            return "pitfalls 超长（>" + PITFALLS_MAX + "）";
        }
        if (q.versionDiff() != null && q.versionDiff().length() > VERSION_MAX) {
            return "versionDiff 超长（>" + VERSION_MAX + "）";
        }
        if (q.followUps() != null) {
            if (q.followUps().size() < FOLLOWUPS_MIN || q.followUps().size() > FOLLOWUPS_MAX) {
                return "followUps 须 1~5 条，实际 " + q.followUps().size();
            }
            for (ParsedQuestion.FollowUp fu : q.followUps()) {
                if (fu.question() == null || fu.question().isBlank()) {
                    return "followUps[].question 必填";
                }
                if (fu.question().length() > FOLLOWUP_QUESTION_MAX) {
                    return "followUps[].question 超长（>" + FOLLOWUP_QUESTION_MAX + "）";
                }
                if (fu.hint() != null && fu.hint().length() > FOLLOWUP_HINT_MAX) {
                    return "followUps[].hint 超长（>" + FOLLOWUP_HINT_MAX + "）";
                }
            }
        }
        if (q.relatedKnowledge() != null && q.relatedKnowledge().size() > RELATED_MAX) {
            return "relatedKnowledge 超限（>" + RELATED_MAX + " 个）";
        }
        if (q.tags() != null) {
            if (q.tags().size() > TAGS_MAX) {
                return "tags 超限（>" + TAGS_MAX + " 个）";
            }
            for (String tag : q.tags()) {
                if (tag != null && tag.length() > TAG_LEN_MAX) {
                    return "tags[] 单项超长（>" + TAG_LEN_MAX + " 字）";
                }
            }
        }
        if (q.enterpriseTags() != null && q.enterpriseTags().size() > ENTERPRISE_TAGS_MAX) {
            return "enterpriseTags 超限（>" + ENTERPRISE_TAGS_MAX + " 个）";
        }
        if (q.difficulty() == null || q.difficulty() < 1 || q.difficulty() > 3) {
            return "difficulty 须为 1/2/3";
        }
        if (q.frequency() == null || q.frequency() < 1 || q.frequency() > 3) {
            return "frequency 须为 1/2/3";
        }
        return null;
    }

    /** R08 代码块语言标注：codeExample 以 ```lang 开头；其余字段每个开启围栏须带语言。 */
    String checkR08(ParsedQuestion q) {
        if (hasText(q.codeExample())) {
            Matcher head = FENCE_PATTERN.matcher(q.codeExample());
            if (!head.find() || head.start() != 0 || head.group(1).isEmpty()) {
                return "codeExample 必须以 ```<语言> 围栏开头";
            }
        }
        List<String> bodyFields = new ArrayList<>();
        bodyFields.add(q.stem());
        bodyFields.add(q.quickAnswer());
        bodyFields.add(q.deepAnalysis());
        bodyFields.add(q.caseStudy());
        bodyFields.add(q.pitfalls());
        bodyFields.add(q.versionDiff());
        for (String field : bodyFields) {
            if (field == null) {
                continue;
            }
            String hit = firstBareFence(field);
            if (hit != null) {
                return "正文围栏代码块缺少语言标注";
            }
        }
        // followUps question/hint 内围栏同样检查
        if (q.followUps() != null) {
            for (ParsedQuestion.FollowUp fu : q.followUps()) {
                if (fu.question() != null && firstBareFence(fu.question()) != null) {
                    return "followUps 围栏代码块缺少语言标注";
                }
                if (fu.hint() != null && firstBareFence(fu.hint()) != null) {
                    return "followUps 围栏代码块缺少语言标注";
                }
            }
        }
        return null;
    }

    /** 逐行状态机找「无语言开启围栏」（裸 ``` 开启）；闭合围栏不违规。 */
    public static String firstBareFence(String text) {
        boolean inCode = false;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    String lang = trimmed.substring(3).trim();
                    if (lang.isEmpty() || !lang.matches("[A-Za-z0-9]+.*")) {
                        return line;
                    }
                    inCode = true;
                } else {
                    inCode = false;
                }
            }
        }
        return null;
    }

    /** R10 结构归属（存在性由 ctx 注入；返回 "B1101|msg" 或 "B3102|msg"）。 */
    String checkR10(ParsedQuestion q, QcContext ctx) {
        if (!ctx.positionExists()) {
            return "B1101|岗位不存在或未上架: " + ctx.positionCode();
        }
        // 预留岗位（question_target=0）禁止导入题目（07 §4.3）
        if (ctx.positionTarget() != null && ctx.positionTarget() == 0) {
            return "B1101|预留岗位（配额 0）禁止导入题目";
        }
        if (!ctx.categoryExists()) {
            return "B1101|分类不存在于该岗位知识树: " + q.categorySlug();
        }
        if (q.knowledgeSlug() != null && !ctx.knowledgeExists()) {
            return "B3102|知识点不存在于该岗位知识树: " + q.knowledgeSlug();
        }
        if (!ctx.missingRelatedSlugs().isEmpty()) {
            return "B3102|relatedKnowledge 不存在于同岗位知识树: " + String.join(",", ctx.missingRelatedSlugs());
        }
        return null;
    }

    /** R11 企业标签防伪造。 */
    String checkR11(ParsedQuestion q, QcContext ctx) {
        if (!ctx.missingEnterpriseTags().isEmpty()) {
            return "企业标签不存在（type=enterprise 同岗位）: " + String.join(",", ctx.missingEnterpriseTags());
        }
        return null;
    }

    // ==================== 警告辅助 ====================

    /** R07 断言命中（正文文本字段，versionDiff 本身不参与——写 versionDiff 是处置动作）。 */
    List<String> findVersionAssertions(ParsedQuestion q) {
        List<String> hits = new ArrayList<>();
        for (String field : bodyTextFields(q)) {
            if (field == null || field.equals(q.versionDiff())) {
                continue;
            }
            Matcher m = versionAssertPattern.matcher(field);
            while (m.find()) {
                hits.add(m.group());
            }
        }
        return hits;
    }

    /** R14 Markdown 轻量规范（标题层级跳跃/表格列数不一致/非代码块裸链接/混入 HTML 标签）。 */
    List<String> checkR14(ParsedQuestion q) {
        List<String> hits = new ArrayList<>();
        for (String field : bodyTextFields(q)) {
            if (field == null) {
                continue;
            }
            List<String> lines = Arrays.asList(field.split("\n", -1));
            int prevHeadingLevel = 0;
            boolean inCode = false;
            int tableCols = -1;
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.startsWith("```")) {
                    inCode = !inCode;
                    continue;
                }
                if (inCode) {
                    continue;   // 代码块内容不做 Markdown 检查（泛型等不误报）
                }
                if (trimmed.startsWith("#")) {
                    int level = 0;
                    while (level < trimmed.length() && trimmed.charAt(level) == '#') {
                        level++;
                    }
                    if (prevHeadingLevel > 0 && level > prevHeadingLevel + 1) {
                        hits.add("标题层级跳跃: " + trimmed);
                    }
                    prevHeadingLevel = level;
                    continue;
                }
                if (trimmed.startsWith("|")) {
                    int cols = countTableColumns(trimmed);
                    if (tableCols >= 0 && cols != tableCols) {
                        hits.add("表格列数不一致");
                    }
                    tableCols = cols;
                    continue;
                }
                String bareLink = firstBareLink(line);
                if (bareLink != null) {
                    hits.add("非代码块裸链接: " + bareLink);
                }
                Matcher html = HTML_TAG_PATTERN.matcher(line);
                if (html.find()) {
                    hits.add("混入 HTML 标签: " + html.group());
                }
            }
        }
        return hits;
    }

    /**
     * 围栏外裸链接判定（R01 优先：URL 形态先被 R01 阻断，本方法只报无协议残余）。
     * 行内 {@code [text](target)}：target 含 http(s):// 或 www. 或以 # 开头（页内锚点）时豁免；
     * 引用式 {@code [text][ref]}：一律视为裸链接（引用定义必然指向外部的书写习惯）。
     */
    public static String firstBareLink(String line) {
        Matcher m = BARE_LINK_PATTERN.matcher(line);
        while (m.find()) {
            String inlineTarget = m.group(1);
            if (inlineTarget == null) {
                return m.group();   // 引用式 [text][ref]
            }
            String target = inlineTarget.trim().toLowerCase(java.util.Locale.ROOT);
            if (target.startsWith("http://") || target.startsWith("https://")
                    || target.startsWith("www.") || target.startsWith("#")) {
                continue;   // URL 形态归 R01；页内锚点不算裸链接
            }
            return m.group();
        }
        return null;
    }

    private static int countTableColumns(String row) {
        long pipes = row.chars().filter(c -> c == '|').count();
        // |a|b|c| → 4 个竖线 3 列；容错行首行尾竖线缺失
        return (int) Math.max(1, pipes - 1);
    }

    // ==================== 工具 ====================

    private static QcVerdict block(String code, String message, ParsedQuestion q) {
        return new QcVerdict(List.of(new QcVerdict.Blocking(code, message)), List.of(), q.frequency());
    }

    /** R01/R02 扫描字段：9 维全部文本 + 自由/企业标签（条目全部文本字段，07 §5）。 */
    private static List<String> textFields(ParsedQuestion q) {
        List<String> fields = new ArrayList<>(bodyTextFields(q));
        fields.add(q.title());
        if (q.tags() != null) {
            fields.addAll(q.tags());
        }
        if (q.enterpriseTags() != null) {
            fields.addAll(q.enterpriseTags());
        }
        return fields;
    }

    /** 正文文本字段（R07/R14 扫描域，不含 versionDiff 本身与 title）。 */
    private static List<String> bodyTextFields(ParsedQuestion q) {
        List<String> fields = new ArrayList<>();
        fields.add(q.stem());
        fields.add(q.quickAnswer());
        fields.add(q.deepAnalysis());
        fields.add(q.caseStudy());
        fields.add(q.codeExample());
        fields.add(q.pitfalls());
        fields.add(q.versionDiff());
        if (q.followUps() != null) {
            for (ParsedQuestion.FollowUp fu : q.followUps()) {
                fields.add(fu.question());
                fields.add(fu.hint());
            }
        }
        return fields;
    }

    /** R09：返回首个相似度 ≥0.85 的既有归一化标题（无则 null）。 */
    static String nearestTitle(String normalized, Set<String> existing) {
        for (String other : existing) {
            if (other.equals(normalized)) {
                continue;   // 完全相同走 R06 upsert 通道，不算近似重复
            }
            if (similarity(normalized, other) >= SIMILARITY_THRESHOLD) {
                return other;
            }
        }
        return null;
    }

    /** 编辑距离相似度 = 1 - distance/maxLen。 */
    public static double similarity(String a, String b) {
        if (a.isEmpty() && b.isEmpty()) {
            return 1.0;
        }
        int max = Math.max(a.length(), b.length());
        return 1.0 - levenshtein(a, b) / (double) max;
    }

    static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[b.length()];
    }

    /** 归一化字数（去全部空白后的字符数，R12 口径）。 */
    static int normalizedTextLength(String s) {
        if (s == null) {
            return 0;
        }
        return s.replaceAll("\\s+", "").length();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    // ---- detail JSON 组装（键名字典序，与 qc_issue.detail JSON 列对齐） ----

    private static String jsonDetail(String message, Object... kvPairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("message", message);
        for (int i = 0; i + 1 < kvPairs.length; i += 2) {
            map.put(String.valueOf(kvPairs[i]), kvPairs[i + 1]);
        }
        return Jsons.write(map);
    }

    private static String jsonListDetail(String message, List<String> items) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("message", message);
        map.put("hits", items);
        return Jsons.write(map);
    }

    /** 极小 JSON 写出器（避免机检纯逻辑依赖完整 ObjectMapper；字符串转义与 QuestionKeys 同规）。 */
    static final class Jsons {
        private Jsons() {
        }

        static String write(Map<String, Object> map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, Object> e : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(QuestionKeys.escape(e.getKey())).append(':').append(value(e.getValue()));
            }
            return sb.append('}').toString();
        }

        private static String value(Object v) {
            if (v == null) {
                return "null";
            }
            if (v instanceof String s) {
                return QuestionKeys.escape(s);
            }
            if (v instanceof Number || v instanceof Boolean) {
                return v.toString();
            }
            if (v instanceof List<?> list) {
                StringBuilder sb = new StringBuilder("[");
                boolean first = true;
                for (Object item : list) {
                    if (!first) {
                        sb.append(',');
                    }
                    first = false;
                    sb.append(value(item));
                }
                return sb.append(']').toString();
            }
            return QuestionKeys.escape(String.valueOf(v));
        }
    }
}
