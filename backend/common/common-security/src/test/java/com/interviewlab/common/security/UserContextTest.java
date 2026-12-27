package com.interviewlab.common.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** UserContext：ThreadLocal 存取 + clear() 防线程池复用泄漏。 */
class UserContextTest {

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void should_hold_and_return_current_principal() {
        UserContext.set(new UserPrincipal(1001L, "alice", "USER"));
        assertThat(UserContext.getUserId()).isEqualTo(1001L);
        assertThat(UserContext.get().username()).isEqualTo("alice");
        assertThat(UserContext.isAdmin()).isFalse();
    }

    @Test
    void should_identify_admin_role() {
        UserContext.set(new UserPrincipal(1L, "root", "ADMIN"));
        assertThat(UserContext.isAdmin()).isTrue();
    }

    @Test
    void should_return_null_when_never_set() {
        assertThat(UserContext.get()).isNull();
        assertThat(UserContext.getUserId()).isNull();
        assertThat(UserContext.isAdmin()).isFalse();
    }

    /** clear() 之后必须不可见（线程池复用防线）。 */
    @Test
    void should_leak_nothing_after_clear() {
        UserContext.set(new UserPrincipal(1001L, "alice", "USER"));
        UserContext.clear();
        assertThat(UserContext.get()).as("clear 后不得残留身份").isNull();
        assertThat(UserContext.getUserId()).isNull();
    }

    /** UserPrincipal 值语义：equals/hashCode/toString。 */
    @Test
    void principal_should_behave_as_value_object() {
        UserPrincipal alice = new UserPrincipal(1001L, "alice", "USER");
        assertThat(alice).isEqualTo(new UserPrincipal(1001L, "alice", "USER"));
        assertThat(alice).isNotEqualTo(new UserPrincipal(1001L, "alice", "ADMIN"));
        assertThat(alice.hashCode()).isEqualTo(new UserPrincipal(1001L, "alice", "USER").hashCode());
        assertThat(alice.toString()).contains("alice").contains("1001");
    }
}
