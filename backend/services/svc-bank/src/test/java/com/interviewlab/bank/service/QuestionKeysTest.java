package com.interviewlab.bank.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * biz_key 与 content_hash（07 §3.1/§3.2 冻结口径；06 §2 必测清单）。
 */
class QuestionKeysTest {

    private final QuestionKeys keys = new QuestionKeys();

    private static ParsedQuestion q(String title, String deep, List<String> related,
                                    List<String> tags, List<ParsedQuestion.FollowUp> followUps) {
        return new ParsedQuestion(0, "java", "collections", "hashmap", title, null,
                "三十字以上的面试速答，用于通过最小长度校验的门槛要求。", deep,
                null, null, null, followUps, null, related, 2, 2, tags, null);
    }

    @Test
    void biz_key_should_bind_position_category_and_normalized_title() {
        String a = keys.bizKey("java", "collections", "HashMap 在 JDK7 和 JDK8 中的实现有什么区别？？");
        String b = keys.bizKey("java", "collections", "hashmap 在 jdk7 和 jdk8 中的实现有什么区别");
        String c = keys.bizKey("frontend", "collections", "hashmap 在 jdk7 和 jdk8 中的实现有什么区别");
        assertThat(a).isEqualTo(b).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(a).isNotEqualTo(c);   // 岗位不同 → 键不同
        assertThat(keys.bizKey("java", "concurrent", "hashmap 在 jdk7 和 jdk8 中的实现有什么区别"))
                .isNotEqualTo(a);        // 分类不同 → 键不同（换分类=新题，07 §3.3）
    }

    @Test
    void content_hash_should_ignore_key_order_and_null_vs_empty() {
        ParsedQuestion a = q("t", "第一版深度解析内容", List.of("a", "b"), List.of("x", "y"), null);
        ParsedQuestion sameButDifferentFieldOrder = new ParsedQuestion(
                0, "java", "collections", "hashmap", "t", null,
                "三十字以上的面试速答，用于通过最小长度校验的门槛要求。", "第一版深度解析内容",
                null, null, null, null, null, List.of("b", "a"), 2, 2, List.of("y", "x"), null);
        assertThat(keys.contentHash(a)).isEqualTo(keys.contentHash(sameButDifferentFieldOrder));
    }

    @Test
    void content_hash_should_dedup_and_sort_related_and_tags() {
        ParsedQuestion a = q("t", "深度解析", List.of("b", "a", "b"), List.of(" x ", "x", "y"), null);
        ParsedQuestion b = q("t", "深度解析", List.of("a", "b"), List.of("y", "x"), null);
        assertThat(keys.contentHash(a)).isEqualTo(keys.contentHash(b));
    }

    @Test
    void content_hash_should_be_sensitive_to_real_content_change() {
        ParsedQuestion a = q("t", "原始深度解析内容", List.of(), List.of(), null);
        ParsedQuestion b = q("t", "修改后的深度解析内容", List.of(), List.of(), null);
        assertThat(keys.contentHash(a)).isNotEqualTo(keys.contentHash(b));
    }

    @Test
    void content_hash_should_keep_followups_order_but_ignore_hint_null_vs_empty() {
        ParsedQuestion withNullHint = q("t", "深度解析", List.of(), List.of(),
                List.of(new ParsedQuestion.FollowUp("问一", null), new ParsedQuestion.FollowUp("问二", "提示")));
        ParsedQuestion withEmptyHint = q("t", "深度解析", List.of(), List.of(),
                List.of(new ParsedQuestion.FollowUp("问一", ""), new ParsedQuestion.FollowUp("问二", "提示")));
        assertThat(keys.contentHash(withNullHint)).isEqualTo(keys.contentHash(withEmptyHint));
        ParsedQuestion reordered = q("t", "深度解析", List.of(), List.of(),
                List.of(new ParsedQuestion.FollowUp("问二", "提示"), new ParsedQuestion.FollowUp("问一", null)));
        assertThat(keys.contentHash(withNullHint)).isNotEqualTo(keys.contentHash(reordered));
    }

    @Test
    void canonical_json_should_escape_and_order_keys() {
        var map = new java.util.TreeMap<String, Object>();
        map.put("b", "引号\"与反斜杠\\");
        map.put("a", 42);
        String json = QuestionKeys.canonicalJson(map);
        assertThat(json).isEqualTo("{\"a\":42,\"b\":\"引号\\\"与反斜杠\\\\\"}");
    }
}
