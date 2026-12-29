package com.interviewlab.admin;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DDL 单源同步防漂移（svc-admin 2 表）：主资源 db/v2_ops_schema.sql（spring.sql.init
 * 自愈建表）与测试资源 db/v2_ops_schema.sql（L2 @Sql 建表）逐字一致。
 */
class DdlSyncTest {

    @Test
    void main_and_test_resource_ddl_must_be_identical() throws Exception {
        Path mainResource = Paths.get("src", "main", "resources", "db", "v2_ops_schema.sql");
        Path testResource = Paths.get("src", "test", "resources", "db", "v2_ops_schema.sql");

        String mainDdl = Files.readString(mainResource, StandardCharsets.UTF_8);
        String testDdl = Files.readString(testResource, StandardCharsets.UTF_8);

        assertThat(testDdl)
                .as("测试 DDL 副本必须与主资源 v2_ops_schema.sql 逐字一致")
                .isEqualTo(mainDdl);
        // 冻结锚点：2 表 + uk_config_key 唯一键 + 审计双索引（04 §3.6 原文特征）
        assertThat(mainDdl).contains("CREATE TABLE IF NOT EXISTS audit_log");
        assertThat(mainDdl).contains("CREATE TABLE IF NOT EXISTS sys_config");
        assertThat(mainDdl).contains("UNIQUE KEY uk_config_key (config_key)");
        assertThat(mainDdl).contains("KEY idx_actor (actor_id, created_at)");
        assertThat(mainDdl).contains("KEY idx_action (action, created_at)");
        // 指定库用法契约：脚本不含 USE（服务内嵌由 JDBC URL 选库）
        assertThat(mainDdl).doesNotContainIgnoringCase("USE v2_ops");
        assertThat(mainDdl).contains("指定库用法");
    }

    @Test
    void config_seed_must_be_idempotent_and_match_frozen_key_list() throws Exception {
        String seed = Files.readString(
                Paths.get("src", "main", "resources", "db", "v2_ops_seed.sql"),
                StandardCharsets.UTF_8);
        assertThat(seed).contains("INSERT IGNORE INTO sys_config");
        // 04 §3.6 sys_config COMMENT 键清单对齐
        assertThat(seed).contains("register.enabled");
        assertThat(seed).contains("ai.chat.daily-limit");
        assertThat(seed).contains("ai.interview.daily-limit");
        assertThat(seed).contains("import.max-questions-per-file");
    }
}
