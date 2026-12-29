package com.interviewlab.learning;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DDL 单源同步防漂移（svc-learning 6 表）：主资源 db/v2_learn_schema.sql（spring.sql.init
 * 自愈建表）与测试资源 db/v2_learn_schema.sql（L2 @Sql 建表）逐字一致。
 */
class DdlSyncTest {

    @Test
    void main_and_test_resource_ddl_must_be_identical() throws Exception {
        Path mainResource = Paths.get("src", "main", "resources", "db", "v2_learn_schema.sql");
        Path testResource = Paths.get("src", "test", "resources", "db", "v2_learn_schema.sql");

        String mainDdl = Files.readString(mainResource, StandardCharsets.UTF_8);
        String testDdl = Files.readString(testResource, StandardCharsets.UTF_8);

        assertThat(testDdl)
                .as("测试 DDL 副本必须与主资源 v2_learn_schema.sql 逐字一致")
                .isEqualTo(mainDdl);
        // 冻结锚点：6 张表 + 个人表唯一键（04 §3.3 原文特征）
        String[] tables = {"favorite", "learn_record", "wrong_book", "note", "review_plan", "route_progress"};
        for (String table : tables) {
            assertThat(mainDdl).contains("CREATE TABLE IF NOT EXISTS " + table);
        }
        assertThat(mainDdl).contains("UNIQUE KEY uk_user_question (user_id, question_id)");
        assertThat(mainDdl).contains("stage           TINYINT NOT NULL DEFAULT 1");
        assertThat(mainDdl).contains("间隔 1/2/4/7/15/30/60 天");
        // 指定库用法契约：脚本不含 USE（服务内嵌由 JDBC URL 选库）
        assertThat(mainDdl).doesNotContainIgnoringCase("USE v2_learn");
        assertThat(mainDdl).contains("指定库用法");
    }
}
