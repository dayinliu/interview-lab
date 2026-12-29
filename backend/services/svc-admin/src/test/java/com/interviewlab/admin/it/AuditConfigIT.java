package com.interviewlab.admin.it;

import com.interviewlab.admin.AdminServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.interviewlab.admin.it.AdminITSupport.admin;
import static com.interviewlab.admin.it.AdminITSupport.anon;
import static com.interviewlab.admin.it.AdminITSupport.get;
import static com.interviewlab.admin.it.AdminITSupport.send;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-ADM2 审计归口与系统配置（O7/O4/O5/O6 真库链路）：
 * O7 异步归口落库（actor 列提取 + detail 原文）与非法 JSON 包裹；
 * /internal 携外网特征头 → 403（InternalAccessFilter 双保险）；
 * O4 检索/过滤/分页（seed 行对账）；O5 种子清单；O6 upsert + 校验；
 * J7 断言要点：审计条数与库实数对账。
 */
@SpringBootTest(classes = AdminServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-ops-tables.sql", "/sql/seed-ops.sql"})
class AuditConfigIT extends AdminITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
        try {
            redis.opsForValue().get("ping"); // 连通性预热（db5）
        } catch (Exception ignored) {
            // Redis 不可用不影响本 IT（缓存已关闭）
        }
    }

    @Test
    void internal_audit_should_ingest_async_with_actor_extraction_and_reject_external_headers() {
        // 携外网特征头 → InternalAccessFilter 403 O2101（02 §6 纵深防御）
        HttpHeaders external = admin();
        external.set("X-Forwarded-For", "1.2.3.4");
        Resp rejected = send(rest, port, "POST", "/internal/ops/audit", external,
                Map.of("service", "svc-bank", "action", "QUESTION_CREATE"));
        assertThat(rejected.status()).isEqualTo(403);
        assertThat(rejected.codeText()).isEqualTo("O2101");

        // 正常归口：actor 列提取 + detail 原文
        Resp ok = send(rest, port, "POST", "/internal/ops/audit", admin(),
                Map.of("service", "svc-user", "action", "USER_DISABLE",
                        "targetType", "user", "targetId", "5",
                        "detail", "{\"actorId\":9,\"actorName\":\"admin\",\"reason\":\"IT 归口\"}",
                        "ip", "10.0.0.2"));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.data().isNull()).isTrue();

        // 非法 JSON detail → 包裹 {"raw":…} 仍可入库
        Resp rawJson = send(rest, port, "POST", "/internal/ops/audit", admin(),
                Map.of("service", "svc-bank", "action", "IMPORT_RUN",
                        "detail", "非JSON文本", "ip", "10.0.0.3"));
        assertThat(rawJson.status()).isEqualTo(200);

        // 异步入库落定（O7 失败不重试；此处等成功写入）：seed 4 行 + 2 次成功归口 = 6
        // （403 拒绝与 G0101 校验失败均不落行）；阈值取 6 防止「仅 seed 达标、
        // 归口未落定」的竞态误通过
        awaitAuditCount(6, 5);

        Integer userDisable = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE service='svc-user' AND action='USER_DISABLE' "
                        + "AND ip='10.0.0.2'",
                Integer.class);
        assertThat(userDisable).isEqualTo(1);
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT actor_id, actor_name, ip, detail FROM audit_log "
                        + "WHERE service='svc-user' AND action='USER_DISABLE' AND ip='10.0.0.2'");
        assertThat(((Number) row.get("actor_id")).longValue()).isEqualTo(9L);
        assertThat(row.get("actor_name")).isEqualTo("admin");
        assertThat(row.get("ip")).isEqualTo("10.0.0.2");
        assertThat(String.valueOf(row.get("detail"))).contains("IT 归口");

        Map<String, Object> rawRow = jdbcTemplate.queryForMap(
                "SELECT detail FROM audit_log WHERE service='svc-bank' AND detail LIKE '%raw%' LIMIT 1");
        assertThat(String.valueOf(rawRow.get("detail"))).contains("非JSON文本");

        // 必填校验 → G0101（envelope 语义化 400）
        Resp invalid = send(rest, port, "POST", "/internal/ops/audit", admin(),
                Map.of("action", "NO_SERVICE"));
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.codeText()).isEqualTo("G0101");
    }

    @Test
    void audit_logs_should_page_and_filter_with_seed_reconciliation() {
        // seed：4 行；按 action=IMPORT_RUN 过滤 → 3 行；created_at 倒序
        Resp all = get(rest, port, "/audit-logs?page=1&size=10", admin());
        assertThat(all.status()).isEqualTo(200);
        assertThat(all.data().get("total").asLong()).isEqualTo(4);
        assertThat(all.data().get("page").asInt()).isEqualTo(1);
        assertThat(all.data().get("size").asInt()).isEqualTo(10);

        Resp imports = get(rest, port, "/audit-logs?page=1&size=10&action=IMPORT_RUN", admin());
        assertThat(imports.data().get("total").asLong()).isEqualTo(3);
        assertThat(imports.data().get("list").get(0).get("actorName").asText()).isEqualTo("admin");
        // 时间格式（03 §4：yyyy-MM-dd HH:mm:ss）
        assertThat(imports.data().get("list").get(0).get("createdAt").asText())
                .matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");

        Resp byActor = get(rest, port, "/audit-logs?page=1&size=10&actorId=9", admin());
        assertThat(byActor.data().get("total").asLong()).isEqualTo(4);

        Resp byOtherActor = get(rest, port, "/audit-logs?page=1&size=10&actorId=5", admin());
        assertThat(byOtherActor.data().get("total").asLong()).isZero();
    }

    @Test
    void configs_should_list_seeds_and_upsert_with_validation() {
        Resp list = get(rest, port, "/configs", admin());
        assertThat(list.status()).isEqualTo(200);
        // seed-ops 复位的 4 键（uk_config_key 幂等不重复；@Sql truncate 后由 seed 复建）
        assertThat(list.data()).hasSize(4);
        assertThat(list.data().toString()).contains("register.enabled")
                .contains("ai.chat.daily-limit").contains("ai.interview.daily-limit")
                .contains("import.max-questions-per-file");

        // O6 更新已存在键（seed register.enabled=false）
        Resp update = send(rest, port, "PUT", "/configs/register.enabled", admin(),
                Map.of("value", "true"));
        assertThat(update.status()).isEqualTo(200);
        String value = jdbcTemplate.queryForObject(
                "SELECT config_value FROM sys_config WHERE config_key='register.enabled'",
                String.class);
        assertThat(value).isEqualTo("true");
        Integer updater = jdbcTemplate.queryForObject(
                "SELECT updated_by FROM sys_config WHERE config_key='register.enabled'",
                Integer.class);
        assertThat(updater).isEqualTo(9);

        // O6 同事务审计（rev-arch F1/rev-sec S1 修复，M6 门禁「管理写 100% 落审计」）：
        // 成功写伴随 CONFIG_UPDATE 行同步落库（同事务，无需等异步归口）
        Map<String, Object> audit = jdbcTemplate.queryForMap(
                "SELECT actor_id, actor_name, target_type, detail FROM audit_log "
                        + "WHERE service='svc-admin' AND action='CONFIG_UPDATE' "
                        + "AND target_id='register.enabled'");
        assertThat(((Number) audit.get("actor_id")).longValue()).isEqualTo(9L);
        assertThat(audit.get("actor_name")).isEqualTo("admin");
        assertThat(audit.get("target_type")).isEqualTo("sys_config");
        // audit_log.detail 为 MySQL JSON 列：存储侧规范化为「冒号后带空格」形制
        assertThat(String.valueOf(audit.get("detail"))).contains("\"mode\": \"update\"");

        // O6 新键创建（qc.highfreq.whitelist.* 留足长度）
        String longKey = "qc.highfreq.whitelist.java.collections";
        Resp create = send(rest, port, "PUT", "/configs/" + longKey, admin(),
                Map.of("value", "并发容器,线程池"));
        assertThat(create.status()).isEqualTo(200);
        Integer created = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_config WHERE config_key='" + longKey + "'",
                Integer.class);
        assertThat(created).isEqualTo(1);
        // create 模式审计同样落行（actor 列提取同构）
        Integer createAudits = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE service='svc-admin' "
                        + "AND action='CONFIG_UPDATE' AND target_id='" + longKey + "'",
                Integer.class);
        assertThat(createAudits).isEqualTo(1);
        String createDetail = jdbcTemplate.queryForObject(
                "SELECT detail FROM audit_log WHERE action='CONFIG_UPDATE' AND target_id='" + longKey + "'",
                String.class);
        assertThat(createDetail).contains("\"mode\": \"create\"");

        // 校验：value 缺失 → G0101；超长值 → G0101（校验失败不写审计——覆盖成功写）
        Resp missingValue = send(rest, port, "PUT", "/configs/any.key", admin(), Map.of());
        assertThat(missingValue.status()).isEqualTo(400);
        assertThat(missingValue.codeText()).isEqualTo("G0101");
        Resp overlong = send(rest, port, "PUT", "/configs/any.key", admin(),
                Map.of("value", "长".repeat(501)));
        assertThat(overlong.codeText()).isEqualTo("G0101");

        // 失败路径零审计：CONFIG_UPDATE 总数仍为 2（一次 update + 一次 create）
        Integer totalConfigAudits = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE action='CONFIG_UPDATE'", Integer.class);
        assertThat(totalConfigAudits).isEqualTo(2);
    }

    private void awaitAuditCount(int expected, int seconds) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        Integer count = 0;
        while (System.nanoTime() < deadline) {
            count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class);
            if (count != null && count >= expected) {
                return;
            }
            try {
                TimeUnit.MILLISECONDS.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        throw new AssertionError("审计异步归口未在 " + seconds + "s 内落定，期望 ≥" + expected
                + " 实际 " + count);
    }
}
