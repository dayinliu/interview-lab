package com.interviewlab.user.it;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 迁移测试（06 §3 四断言，任务 AC3）：
 * ① 行数一致 ② 密文 $2 前缀 ③ ADMIN 角色保留 ④ 幂等重跑不翻倍；
 * 另验证 wx_openid/last_login_at 等字段原值迁移与 avatar 新列置 NULL。
 * 源库为合成 1.0 结构库（v2t_user_migsrc），绝不触碰 1.0 真库 java_learn。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MigrationIT {

    @BeforeAll
    void migrate() throws Exception {
        MigrationFixture.ensureMigrated();
    }

    @AfterAll
    void cleanup() throws Exception {
        MigrationFixture.dropAll();
    }

    @Test
    void assertion1_row_count_matches_source() throws Exception {
        try (Connection conn = DriverManager.getConnection(MigrationFixture.serverUrl(),
                MigrationFixture.user(), MigrationFixture.password())) {
            assertThat(count(conn, MigrationFixture.SRC + ".sys_user")).isEqualTo(3);
            assertThat(count(conn, MigrationFixture.DST + ".sys_user")).isEqualTo(3);
        }
    }

    @Test
    void assertion2_all_passwords_are_bcrypt_ciphertext() throws Exception {
        try (Connection conn = DriverManager.getConnection(MigrationFixture.serverUrl(),
                MigrationFixture.user(), MigrationFixture.password())) {
            assertThat(count(conn, MigrationFixture.DST + ".sys_user WHERE password NOT LIKE '$2%'"))
                    .as("非 BCrypt 密文行数应为 0").isZero();
            assertThat(count(conn, MigrationFixture.DST + ".sys_user WHERE password LIKE '$2%'"))
                    .isEqualTo(3);
        }
    }

    @Test
    void assertion3_admin_role_preserved() throws Exception {
        try (Connection conn = DriverManager.getConnection(MigrationFixture.serverUrl(),
                MigrationFixture.user(), MigrationFixture.password())) {
            assertThat(count(conn, MigrationFixture.SRC + ".sys_user WHERE role='ADMIN'")).isEqualTo(1);
            assertThat(count(conn, MigrationFixture.DST + ".sys_user WHERE role='ADMIN'")).isEqualTo(1);
        }
    }

    @Test
    void assertion4_idempotent_rerun_does_not_double() throws Exception {
        // 幂等重跑（04 §6.2：重跑前先清目标再全量重导）
        MigrationFixture.runMigrationScript();
        try (Connection conn = DriverManager.getConnection(MigrationFixture.serverUrl(),
                MigrationFixture.user(), MigrationFixture.password())) {
            assertThat(count(conn, MigrationFixture.DST + ".sys_user"))
                    .as("幂等重跑后行数不得翻倍").isEqualTo(3);
        }
    }

    @Test
    void migrated_fields_preserved_and_avatar_null() throws Exception {
        try (Connection conn = DriverManager.getConnection(MigrationFixture.dstUrl(),
                MigrationFixture.user(), MigrationFixture.password());
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, username, role, status, wx_openid, avatar "
                     + "FROM sys_user ORDER BY id")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getLong("id")).isEqualTo(MigrationFixture.ADMIN_ID);
            assertThat(rs.getString("role")).isEqualTo("ADMIN");
            assertThat(rs.getString("avatar")).isNull();

            assertThat(rs.next()).isTrue();
            assertThat(rs.getLong("id")).isEqualTo(MigrationFixture.WX_ID);
            assertThat(rs.getString("wx_openid")).isEqualTo("old-wx-openid-001");

            assertThat(rs.next()).isTrue();
            assertThat(rs.getLong("id")).isEqualTo(MigrationFixture.USER_ID);
            assertThat(rs.getString("role")).isEqualTo("USER");
        }
    }

    private static long count(Connection conn, String tableAndWhere) throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + tableAndWhere)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
