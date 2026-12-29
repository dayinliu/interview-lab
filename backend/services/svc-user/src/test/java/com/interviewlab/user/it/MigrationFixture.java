package com.interviewlab.user.it;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 迁移测试夹具（06 §3 迁移测试）：合成 1.0 结构空库（含 1 ADMIN + 1 绑定 wx_openid +
 * 1 普通用户，BCrypt 密文运行期生成）→ 执行 deploy/v2/scripts/migrate-sys-user.sql（真实脚本
 * 文本，库名替换为 v2t_ 隔离库）→ 四断言 → 幂等重跑。
 *
 * <p>全部使用 v2t_ 前缀合成库（v2t_user_migsrc / v2t_user_migdst），不触碰 1.0 java_learn
 * 真库（只读红线）与本机真实 v2_user。</p>
 */
final class MigrationFixture {

    static final String SRC = "v2t_user_migsrc";
    static final String DST = "v2t_user_migdst";

    /** 合成老账号明文（BCrypt 密文运行期生成，04 §6.1「密文原样迁移」验证锚点）。 */
    static final String OLD_ADMIN_PASS = "old-admin-secret1";
    static final String OLD_WX_PASS = "old-wx-secret01";
    static final String OLD_USER_PASS = "old-user-secret1";

    static final long ADMIN_ID = 101;
    static final long WX_ID = 102;
    static final long USER_ID = 103;

    private MigrationFixture() {
    }

    static String host() {
        return env("DB_HOST", "localhost");
    }

    static String port() {
        return env("DB_PORT", "3307");
    }

    static String user() {
        return env("DB_USER", "root");
    }

    static String password() {
        return env("DB_PASSWORD", "v2-local-test");
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    static String serverUrl() {
        return "jdbc:mysql://" + host() + ":" + port()
                + "/?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
                + "&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true";
    }

    static String dstUrl() {
        return "jdbc:mysql://" + host() + ":" + port() + "/" + DST
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
                + "&useSSL=false&allowPublicKeyRetrieval=true";
    }

    /** 建 1.0 结构源库并造 3 个合成老账号（幂等：RECREATE 清残留）。 */
    static void prepareSource() throws SQLException {
        try (Connection conn = DriverManager.getConnection(serverUrl(), user(), password())) {
            exec(conn, "DROP DATABASE IF EXISTS " + SRC);
            exec(conn, "CREATE DATABASE " + SRC + " DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_general_ci");
            exec(conn, "USE " + SRC);
            // 1.0 结构（backend/src/main/resources/schema.sql sys_user 定义，只读参考）
            exec(conn, """
                    CREATE TABLE sys_user (
                      id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
                      username      VARCHAR(50)  NOT NULL COMMENT '登录名',
                      password      VARCHAR(100) NOT NULL COMMENT 'BCrypt 密文',
                      nickname      VARCHAR(50)  NULL COMMENT '昵称',
                      role          VARCHAR(20)  NOT NULL DEFAULT 'USER' COMMENT 'USER/ADMIN',
                      status        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 正常 0 禁用',
                      wx_openid     VARCHAR(64)  NULL COMMENT '微信openid（扫码登录绑定）',
                      created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                      last_login_at DATETIME     NULL,
                      PRIMARY KEY (id),
                      UNIQUE KEY uk_username (username),
                      UNIQUE KEY uk_wx_openid (wx_openid)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='用户'
                    """);
            BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
            insertUser(conn, ADMIN_ID, "old_admin", encoder.encode(OLD_ADMIN_PASS), "老管理员", "ADMIN", 1, null);
            insertUser(conn, WX_ID, "old_wxuser", encoder.encode(OLD_WX_PASS), "老微信用户", "USER", 1, "old-wx-openid-001");
            insertUser(conn, USER_ID, "old_user", encoder.encode(OLD_USER_PASS), "老用户", "USER", 1, null);
        }
    }

    /**
     * 执行真实迁移脚本（读取 deploy/v2/scripts/migrate-sys-user.sql 全文，
     * 库名 java_learn→SRC、v2_user→DST 替换后逐语句执行；幂等可重复调用）。
     */
    static void runMigrationScript() throws IOException, SQLException {
        Path script = Paths.get("..", "..", "..", "deploy", "v2", "scripts", "migrate-sys-user.sql")
                .toAbsolutePath().normalize();
        String sql = Files.readString(script, StandardCharsets.UTF_8)
                .replace("java_learn", SRC)
                .replace("v2_user", DST);
        List<String> statements = splitStatements(sql);
        try (Connection conn = DriverManager.getConnection(serverUrl(), user(), password())) {
            for (String statement : statements) {
                try (Statement st = conn.createStatement()) {
                    st.execute(statement);
                }
            }
        }
    }

    /** 建 1.0 源库 + 执行迁移（幂等，两个迁移测试类共用）。 */
    static void ensureMigrated() throws Exception {
        prepareSource();
        runMigrationScript();
    }

    static void dropAll() throws SQLException {
        try (Connection conn = DriverManager.getConnection(serverUrl(), user(), password())) {
            exec(conn, "DROP DATABASE IF EXISTS " + SRC);
            exec(conn, "DROP DATABASE IF EXISTS " + DST);
        }
    }

    private static void insertUser(Connection conn, long id, String username, String bcrypt,
                                   String nickname, String role, int status, String wxOpenid) throws SQLException {
        String sql = "INSERT INTO sys_user (id, username, password, nickname, role, status, wx_openid) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.setString(2, username);
            ps.setString(3, bcrypt);
            ps.setString(4, nickname);
            ps.setString(5, role);
            ps.setInt(6, status);
            ps.setString(7, wxOpenid);
            ps.executeUpdate();
        }
    }

    private static void exec(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    /** 脚本分句：剔除 -- 注释行后按 ';' 切分（本脚本字符串字面量不含分号）。 */
    static List<String> splitStatements(String sql) {
        StringBuilder cleaned = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("--")) {
                continue;
            }
            cleaned.append(line).append('\n');
        }
        List<String> statements = new ArrayList<>();
        for (String part : cleaned.toString().split(";")) {
            String statement = part.trim();
            if (!statement.isEmpty()) {
                statements.add(statement);
            }
        }
        return statements;
    }
}
