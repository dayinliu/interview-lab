package com.interviewlab.bank.service;

import java.util.Locale;

/**
 * 标题归一化（07 §3.1，冻结算法逐字实现）：
 *
 * <ol>
 *   <li>全角转半角：U+FF01~U+FF5E → U+0021~U+007E；全角空格 U+3000 → U+0020；</li>
 *   <li>去除首尾空白；</li>
 *   <li>内部连续空白（含全角空格）合一为单个空格；</li>
 *   <li>英文字母统一小写（Locale.ROOT，避免土耳其 I 陷阱）；</li>
 *   <li>循环剥离尾部标点：？ ? 。 . 、 ， , ！ ! 与其后的空白。</li>
 * </ol>
 *
 * <p>导入器与 B14 手工建题共用同一实现（保证双入口 biz_key 一致）。
 * 示例：{@code HashMap 在 JDK7 和 JDK8 中的实现有什么区别？？} ≡
 * {@code hashmap 在 jdk7 和 jdk8 中的实现有什么区别}（07 §3.1）。</p>
 */
public final class TitleNormalizer {

    private TitleNormalizer() {
    }

    /** 步骤 5 的尾部标点集（与其后的空白一起循环剥离）。 */
    private static final String TRAILING_PUNCT = "？?。，,、.！!";

    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        // 1 全角→半角（U+FF01~U+FF5E 平移 0xFEE0；全角空格 U+3000 → U+0020）
        StringBuilder sb = new StringBuilder(raw.length());
        raw.chars().forEach(c -> {
            if (c == 0x3000) {
                sb.append(' ');
            } else if (c >= 0xFF01 && c <= 0xFF5E) {
                sb.append((char) (c - 0xFEE0));
            } else {
                sb.append((char) c);
            }
        });
        // 2+3 首尾去空白 + 内部连续空白合一（String.split("\\s+") 以单空格重连，
        // 全角空格已在步骤 1 归一为半角空格，被 \s 覆盖）
        String[] parts = sb.toString().trim().split("\\s+");
        String collapsed = String.join(" ", parts);
        // 4 小写（Locale.ROOT）
        String lowered = collapsed.toLowerCase(Locale.ROOT);
        // 5 循环剥离尾部标点与其后的空白
        return stripTrailingPunct(lowered);
    }

    private static String stripTrailingPunct(String s) {
        String cur = s;
        while (!cur.isEmpty()) {
            char last = cur.charAt(cur.length() - 1);
            if (last == ' ' || TRAILING_PUNCT.indexOf(last) >= 0) {
                cur = cur.substring(0, cur.length() - 1);
            } else {
                break;
            }
        }
        return cur;
    }
}
