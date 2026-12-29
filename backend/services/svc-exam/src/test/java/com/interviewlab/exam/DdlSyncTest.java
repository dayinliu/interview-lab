package com.interviewlab.exam;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DDL 单源同步防漂移（svc-exam 4 表）：主资源 db/v2_exam_schema.sql（spring.sql.init
 * 自愈建表）与测试资源 db/v2_exam_schema.sql（L2 @Sql 建表）逐字一致。
 */
class DdlSyncTest {

    @Test
    void main_and_test_resource_ddl_must_be_identical() throws Exception {
        Path mainResource = Paths.get("src", "main", "resources", "db", "v2_exam_schema.sql");
        Path testResource = Paths.get("src", "test", "resources", "db", "v2_exam_schema.sql");

        String mainDdl = Files.readString(mainResource, StandardCharsets.UTF_8);
        String testDdl = Files.readString(testResource, StandardCharsets.UTF_8);

        assertThat(testDdl)
                .as("测试 DDL 副本必须与主资源 v2_exam_schema.sql 逐字一致")
                .isEqualTo(mainDdl);
        // 冻结锚点：4 张表 + 快照列 + 自评公式注释（04 §3.4 原文特征）
        String[] tables = {"exam_paper", "paper_question", "exam_attempt", "attempt_answer"};
        for (String table : tables) {
            assertThat(mainDdl).contains("CREATE TABLE IF NOT EXISTS " + table);
        }
        assertThat(mainDdl).contains("UNIQUE KEY uk_paper_question (paper_id, question_id)");
        assertThat(mainDdl).contains("UNIQUE KEY uk_attempt_question (attempt_id, question_id)");
        assertThat(mainDdl).contains("score=Σ(10×{0:0,1:0.6,2:1})/题数×10");
        // 指定库用法契约：脚本不含 USE（服务内嵌由 JDBC URL 选库）
        assertThat(mainDdl).doesNotContainIgnoringCase("USE v2_exam");
        assertThat(mainDdl).contains("指定库用法");
    }
}
