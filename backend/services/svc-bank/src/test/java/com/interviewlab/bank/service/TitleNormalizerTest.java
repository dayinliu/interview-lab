package com.interviewlab.bank.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 标题归一化（07 §3.1 冻结算法逐条覆盖；06 §2 svc-bank 必测清单第 1 项）。
 */
class TitleNormalizerTest {

    @Test
    void should_normalize_document_example_to_same_key() {
        // 07 §3.1 官方示例：全角问号 + 大小写差异 → 同一归一化结果
        String a = TitleNormalizer.normalize("HashMap 在 JDK7 和 JDK8 中的实现有什么区别？？");
        String b = TitleNormalizer.normalize("hashmap 在 jdk7 和 jdk8 中的实现有什么区别");
        assertThat(a).isEqualTo(b);
        assertThat(a).isEqualTo("hashmap 在 jdk7 和 jdk8 中的实现有什么区别");
    }

    @Test
    void should_convert_fullwidth_to_halfwidth() {
        // 全角字母/数字/标点 U+FF01~U+FF5E → U+0021~U+007E；全角空格 U+3000 → U+0020
        assertThat(TitleNormalizer.normalize("ＡＢＣ１２３！？"))
                .isEqualTo("abc123");
        assertThat(TitleNormalizer.normalize("并发　编程")).isEqualTo("并发 编程");
    }

    @Test
    void should_trim_and_collapse_internal_whitespace() {
        assertThat(TitleNormalizer.normalize("  线程池   核心　参数  ")).isEqualTo("线程池 核心 参数");
    }

    @Test
    void should_lowercase_with_root_locale() {
        // Locale.ROOT：土耳其 I 陷阱不出现；I → i 而非 ı
        assertThat(TitleNormalizer.normalize("INTERFACE")).isEqualTo("interface");
    }

    @Test
    void should_strip_trailing_punctuation_in_loop() {
        assertThat(TitleNormalizer.normalize("说说 HashMap 的原理？？。、，！ ")).isEqualTo("说说 hashmap 的原理");
        assertThat(TitleNormalizer.normalize("什么是 fail-fast?")).isEqualTo("什么是 fail-fast");
        assertThat(TitleNormalizer.normalize("什么是 fail-fast。。？")).isEqualTo("什么是 fail-fast");
    }

    @Test
    void should_keep_middle_punctuation_and_handle_null() {
        assertThat(TitleNormalizer.normalize("A、B、C 的区别？")).isEqualTo("a、b、c 的区别");
        assertThat(TitleNormalizer.normalize(null)).isEmpty();
        assertThat(TitleNormalizer.normalize("")).isEmpty();
    }
}
