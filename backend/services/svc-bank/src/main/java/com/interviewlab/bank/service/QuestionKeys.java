package com.interviewlab.bank.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * 题目唯一键与内容哈希（07 §3.1/§3.2，冻结算法）：
 *
 * <ul>
 *   <li><b>biz_key</b> = sha256(positionCode:categorySlug:normalizedTitle)，CHAR(64)
 *       小写十六进制；uk_biz_key 唯一，增量导入 upsert 权威键（修复 1.0 D4），
 *       手工建题撞键返回 B4101；</li>
 *   <li><b>content_hash</b> = sha256(canonicalJSON(9 维内容 + 难度/频度 + 标签))，
 *       canonicalJSON：键名字典序、无空白分隔、UTF-8 字节序、NULL 以空串参与、
 *       followUps 保持数组顺序；relatedKnowledge 排序去重后参与（存储保留原顺序）；
 *       tags/enterpriseTags 去空白+排序+去重后参与；
 *       不参与哈希：position/categorySlug/title（已由 biz_key 锁定）、schemaVersion、
 *       status/view_count 等库内字段。</li>
 * </ul>
 */
@Component
public class QuestionKeys {

    /** biz_key：sha256(positionCode:categorySlug:normalizedTitle)。 */
    public String bizKey(String positionCode, String categorySlug, String title) {
        String material = positionCode + ":" + categorySlug + ":" + TitleNormalizer.normalize(title);
        return sha256Hex(material);
    }

    /** content_hash：canonicalJSON(ParsedQuestion 可变内容) 的 sha256。 */
    public String contentHash(ParsedQuestion q) {
        TreeMap<String, Object> map = new TreeMap<>();
        map.put("caseStudy", nvl(q.caseStudy()));
        map.put("codeExample", nvl(q.codeExample()));
        map.put("deepAnalysis", nvl(q.deepAnalysis()));
        map.put("difficulty", q.difficulty());
        map.put("followUps", followUpsCanonical(q.followUps()));
        map.put("frequency", q.frequency());
        map.put("knowledgeSlug", nvl(q.knowledgeSlug()));
        map.put("pitfalls", nvl(q.pitfalls()));
        map.put("quickAnswer", nvl(q.quickAnswer()));
        map.put("relatedKnowledge", sortedDedup(q.relatedKnowledge()));
        map.put("stem", nvl(q.stem()));
        map.put("tags", normalizedList(q.tags()));
        map.put("enterpriseTags", normalizedList(q.enterpriseTags()));
        map.put("versionDiff", nvl(q.versionDiff()));
        return sha256Hex(canonicalJson(map));
    }

    private static String nvl(String s) {
        return s != null ? s : "";
    }

    /** followUps：保持数组顺序，键名字典序。 */
    private static List<String> followUpsCanonical(List<ParsedQuestion.FollowUp> followUps) {
        List<String> out = new ArrayList<>();
        if (followUps != null) {
            for (ParsedQuestion.FollowUp fu : followUps) {
                TreeMap<String, Object> m = new TreeMap<>();
                m.put("hint", nvl(fu.hint()));
                m.put("question", nvl(fu.question()));
                out.add(canonicalJson(m));
            }
        }
        return out;
    }

    /** 去空白 + 排序 + 去重（tags/enterpriseTags/relatedKnowledge 参与口径）。 */
    private static List<String> sortedDedup(List<String> list) {
        return normalizedList(list);
    }

    private static List<String> normalizedList(List<String> list) {
        if (list == null) {
            return List.of();
        }
        return list.stream()
                .map(s -> s == null ? "" : s.trim())
                .filter(s -> !s.isEmpty())
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * canonicalJSON：TreeMap 键字典序 + 无空白分隔 + 字符串最小 JSON 转义 +
     * NULL→空串（构造前已归一）；数字直接十进制。
     */
    static String canonicalJson(TreeMap<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (java.util.Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(escape(e.getKey())).append(':');
            sb.append(valueJson(e.getValue()));
        }
        return sb.append('}').toString();
    }

    @SuppressWarnings("unchecked")
    private static String valueJson(Object v) {
        if (v == null) {
            return "\"\"";
        }
        if (v instanceof String s) {
            return escape(s);
        }
        if (v instanceof Number n) {
            return n.toString();
        }
        if (v instanceof Boolean b) {
            return b.toString();
        }
        if (v instanceof List<?> list) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(valueJson(item));
            }
            return sb.append(']').toString();
        }
        if (v instanceof TreeMap<?, ?> tree) {
            TreeMap<String, Object> cast = (TreeMap<String, Object>) tree;
            return canonicalJson(cast);
        }
        throw new IllegalArgumentException("canonicalJSON 不支持的类型: " + v.getClass());
    }

    /** 最小 JSON 字符串转义（RFC 8259 必转集，无空白冗余）。 */
    public static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    static String sha256Hex(String material) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 实现", e);
        }
    }
}
