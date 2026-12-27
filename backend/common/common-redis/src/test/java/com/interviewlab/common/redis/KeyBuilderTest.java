package com.interviewlab.common.redis;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** KeyBuilder：lab:{svc}:{domain}:{key} 强制格式（02 §9）。 */
class KeyBuilderTest {

    @Test
    void should_build_standard_key_format() {
        assertThat(KeyBuilder.build("user", "auth", "blacklist:abc")).
                isEqualTo("lab:user:auth:blacklist:abc");
        // key 段可含冒号（业务子键），svc/domain 段不可
        assertThat(KeyBuilder.build(KeyBuilder.SVC_AI, KeyBuilder.DOMAIN_QUOTA, "20261227:1001"))
                .isEqualTo("lab:ai:quota:20261227:1001");
    }

    @Test
    void should_reject_empty_or_null_segments() {
        assertThatThrownBy(() -> KeyBuilder.build("", "auth", "k")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KeyBuilder.build("user", " ", "k")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KeyBuilder.build("user", null, "k")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KeyBuilder.build("user", "auth", null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_colon_or_whitespace_in_svc_and_domain_segments() {
        assertThatThrownBy(() -> KeyBuilder.build("user:x", "auth", "k")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KeyBuilder.build("user", "a b", "k")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_expose_service_prefix_constants_matching_service_split() {
        assertThat(KeyBuilder.SVC_USER).isEqualTo("user");
        assertThat(KeyBuilder.SVC_BANK).isEqualTo("bank");
        assertThat(KeyBuilder.SVC_LEARNING).isEqualTo("learning");
        assertThat(KeyBuilder.SVC_EXAM).isEqualTo("exam");
        assertThat(KeyBuilder.SVC_AI).isEqualTo("ai");
        assertThat(KeyBuilder.SVC_ADMIN).isEqualTo("admin");
        assertThat(KeyBuilder.PREFIX).isEqualTo("lab");
    }
}
