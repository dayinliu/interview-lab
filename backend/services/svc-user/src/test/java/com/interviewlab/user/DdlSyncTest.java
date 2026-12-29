package com.interviewlab.user;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DDL 单源同步防漂移：deploy/v2/scripts/v2-user-schema.sql（04 §3.1 原文）、
 * 主资源 db/v2_user_schema.sql（spring.sql.init 自愈建表，arch R1 F-ARCH-01）、
 * 测试资源 db/v2_user_schema.sql（L2 @Sql 建表）三方必须逐字一致。
 * （surefire/failsafe 工作目录为模块目录，故三级上级即仓库根。）
 */
class DdlSyncTest {

    @Test
    void deploy_main_and_test_resource_ddl_must_be_identical() throws Exception {
        Path repoRootScript = Paths.get("..", "..", "..", "deploy", "v2", "scripts", "v2-user-schema.sql");
        Path mainResource = Paths.get("src", "main", "resources", "db", "v2_user_schema.sql");
        Path testResource = Paths.get("src", "test", "resources", "db", "v2_user_schema.sql");

        String deployDdl = Files.readString(repoRootScript.toAbsolutePath().normalize(), StandardCharsets.UTF_8);
        String mainDdl = Files.readString(mainResource, StandardCharsets.UTF_8);
        String resourceDdl = Files.readString(testResource, StandardCharsets.UTF_8);

        assertThat(mainDdl)
                .as("主资源 DDL（spring.sql.init）必须与 deploy/v2/scripts/v2-user-schema.sql 逐字一致")
                .isEqualTo(deployDdl);
        assertThat(resourceDdl)
                .as("测试 DDL 副本必须与 deploy/v2/scripts/v2-user-schema.sql 逐字一致")
                .isEqualTo(deployDdl);
        // 冻结锚点：脚本必须包含三张表（user_avatar 为头像接口增量，三方同步）
        assertThat(deployDdl).contains("CREATE TABLE IF NOT EXISTS sys_user");
        assertThat(deployDdl).contains("CREATE TABLE IF NOT EXISTS user_login_log");
        assertThat(deployDdl).contains("CREATE TABLE IF NOT EXISTS user_avatar");
        // 指定库用法契约（arch R1 F-ARCH-01）：脚本不含 USE（服务内嵌由 JDBC URL 选库），
        // 头部注释必须说明直挂客户端时的指定库用法
        assertThat(deployDdl).doesNotContainIgnoringCase("USE v2_user");
        assertThat(deployDdl).contains("指定库用法");
    }
}
