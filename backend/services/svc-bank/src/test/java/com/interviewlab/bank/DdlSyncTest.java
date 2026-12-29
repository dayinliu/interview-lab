package com.interviewlab.bank;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DDL 单源同步防漂移（svc-bank 13 表）：主资源 db/v2_bank_schema.sql（spring.sql.init
 * 自愈建表）与测试资源 db/v2_bank_schema.sql（L2 @Sql 建表）逐字一致。
 * （deploy/v2/scripts 副本自 M3 发布工序补齐——M2 写边界仅限本模块，故校验两级。）
 */
class DdlSyncTest {

    @Test
    void main_and_test_resource_ddl_must_be_identical() throws Exception {
        Path mainResource = Paths.get("src", "main", "resources", "db", "v2_bank_schema.sql");
        Path testResource = Paths.get("src", "test", "resources", "db", "v2_bank_schema.sql");

        String mainDdl = Files.readString(mainResource, StandardCharsets.UTF_8);
        String testDdl = Files.readString(testResource, StandardCharsets.UTF_8);

        assertThat(testDdl)
                .as("测试 DDL 副本必须与主资源 v2_bank_schema.sql 逐字一致")
                .isEqualTo(mainDdl);
        // 冻结锚点：13 张表 + 唯一业务键 + ngram 全文索引（04 §3.2 原文特征）
        String[] tables = {"position", "category", "knowledge_node", "question", "tag",
                "question_tag", "import_batch", "qc_issue", "route", "route_stage",
                "route_stage_item", "collection", "collection_item"};
        for (String table : tables) {
            assertThat(mainDdl).contains("CREATE TABLE IF NOT EXISTS " + table);
        }
        assertThat(mainDdl).contains("UNIQUE KEY uk_biz_key (biz_key)");
        assertThat(mainDdl).contains("WITH PARSER ngram");
        // 指定库用法契约：脚本不含 USE（服务内嵌由 JDBC URL 选库）
        assertThat(mainDdl).doesNotContainIgnoringCase("USE v2_bank");
        assertThat(mainDdl).contains("指定库用法");
    }
}
