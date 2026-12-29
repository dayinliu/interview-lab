package com.interviewlab.bank.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewlab.bank.BankServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1 权限矩阵与分页边界（05 §2 访问控制矩阵逐档核对，任务测试用例 T1）：
 * 匿名列表/搜索/树、登录详情（B2101 引导）、随机抽题（G0201）、管理档二次校验（O2101）、
 * 分页 size>100 G0101 与超界空页。
 */
@SpringBootTest(classes = BankServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-bank-tables.sql", "/sql/seed-bank-taxonomy.sql"})
class BankAccessControlIT extends BankITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private com.interviewlab.bank.mapper.QuestionMapper questionMapper;

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
    }

    /** 铺底：导入 1 条标杆题并上架（qc 通过无 issue → 过质检门禁）。 */
    private long publishBenchmark1() throws Exception {
        Resp imported = importFiles(rest, port,
                Map.of("java-benchmark-1.json", sample("java-benchmark-1.json")), false);
        assertThat(imported.status()).isEqualTo(200);
        long id = questionMapper.selectList(null).get(0).getId();
        Resp publish = send(rest, port, "PUT", "/admin/questions/" + id + "/status?status=1",
                admin(), null);
        assertThat(publish.status()).as("上架应过门禁: %s", publish.body()).isEqualTo(200);
        return id;
    }

    @Test
    void anonymous_should_browse_taxonomy_list_search_but_not_detail_nor_random() throws Exception {
        long questionId = publishBenchmark1();

        // B1/B2/B3 匿名浏览
        assertThat(get(rest, port, "/positions", anon()).status()).isEqualTo(200);
        assertThat(get(rest, port, "/categories?position=java", anon()).status()).isEqualTo(200);
        assertThat(get(rest, port, "/knowledge/tree?position=java&category=collections", anon())
                .status()).isEqualTo(200);

        // B4 列表匿名（无答案字段）——上架题可见
        Resp list = get(rest, port, "/questions?page=1&size=10", anon());
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.data().get("total").asLong()).isEqualTo(1);

        // B7 搜索匿名
        Resp search = get(rest, port, "/search?q=" + java.net.URLEncoder.encode("树化",
                java.nio.charset.StandardCharsets.UTF_8), anon());
        assertThat(search.status()).isEqualTo(200);
        assertThat(search.data().get("total").asLong()).isGreaterThanOrEqualTo(1);

        // B5 详情匿名 → 403 B2101（引导登录）；登录 → 200 全字段；不存在 → 404 B3101
        Resp anonDetail = get(rest, port, "/questions/" + questionId, anon());
        assertThat(anonDetail.status()).isEqualTo(403);
        assertThat(anonDetail.codeText()).isEqualTo("B2101");
        Resp userDetail = get(rest, port, "/questions/" + questionId, user(1));
        assertThat(userDetail.status()).isEqualTo(200);
        assertThat(userDetail.data().get("quickAnswer").asText()).isNotBlank();
        assertThat(userDetail.data().get("deepAnalysis").asText()).isNotBlank();
        Resp missing = get(rest, port, "/questions/99999", user(1));
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("B3101");

        // B6 随机抽题：匿名 → 401 G0201；登录 → 200（默认 5，不足返回全部）
        Resp anonRandom = get(rest, port, "/questions/random", anon());
        assertThat(anonRandom.status()).isEqualTo(401);
        assertThat(anonRandom.codeText()).isEqualTo("G0201");
        Resp userRandom = get(rest, port, "/questions/random", user(1));
        assertThat(userRandom.status()).isEqualTo(200);
        assertThat(userRandom.data().size()).isLessThanOrEqualTo(5);
    }

    @Test
    void admin_endpoints_should_require_admin_role_from_gateway_headers() throws Exception {
        publishBenchmark1();
        // 匿名与 USER 档 → 服务端二次校验 403 O2101（网关 RoleCheck 的双保险）
        Resp anonymous = get(rest, port, "/admin/questions?page=1&size=10", anon());
        assertThat(anonymous.status()).isEqualTo(403);
        assertThat(anonymous.codeText()).isEqualTo("O2101");
        Resp userAttempt = get(rest, port, "/admin/questions?page=1&size=10", user(1));
        assertThat(userAttempt.status()).isEqualTo(403);
        assertThat(userAttempt.codeText()).isEqualTo("O2101");
        Resp adminOk = get(rest, port, "/admin/questions?page=1&size=10", admin());
        assertThat(adminOk.status()).isEqualTo(200);
        assertThat(adminOk.data().get("total").asLong()).isEqualTo(1);
    }

    @Test
    void param_validation_should_map_b1101_b3102_g0101_and_empty_page_beyond_total()
            throws Exception {
        publishBenchmark1();
        // B2 position 未知 → 400 B1101；B3 分类未知 → 404 B3102
        Resp badPosition = get(rest, port, "/categories?position=ghost", anon());
        assertThat(badPosition.status()).isEqualTo(400);
        assertThat(badPosition.codeText()).isEqualTo("B1101");
        Resp badCategory = get(rest, port, "/knowledge/tree?position=java&category=ghost", anon());
        assertThat(badCategory.status()).isEqualTo(404);
        assertThat(badCategory.codeText()).isEqualTo("B3102");
        // B4 枚举外难度 → B1102；未知排序字段 → G0101（05 §5.2 白名单）
        Resp badDifficulty = get(rest, port, "/questions?page=1&size=10&difficulty=9", anon());
        assertThat(badDifficulty.status()).isEqualTo(400);
        assertThat(badDifficulty.codeText()).isEqualTo("B1102");
        Resp badSort = get(rest, port, "/questions?page=1&size=10&sort=banana", anon());
        assertThat(badSort.status()).isEqualTo(400);
        assertThat(badSort.codeText()).isEqualTo("G0101");
        // 分页边界：size>100 → 400 G0101；size=100 通过；页码超界 → 空页 total 保持
        Resp oversize = get(rest, port, "/questions?page=1&size=101", anon());
        assertThat(oversize.status()).isEqualTo(400);
        assertThat(oversize.codeText()).isEqualTo("G0101");
        Resp maxsize = get(rest, port, "/questions?page=1&size=100", anon());
        assertThat(maxsize.status()).isEqualTo(200);
        Resp beyond = get(rest, port, "/questions?page=99&size=20", anon());
        assertThat(beyond.status()).isEqualTo(200);
        assertThat(beyond.data().get("list").size()).isZero();
        assertThat(beyond.data().get("total").asLong()).isEqualTo(1);
        // B7 空 q → G0101
        Resp emptyQuery = get(rest, port, "/search?q=", anon());
        assertThat(emptyQuery.status()).isEqualTo(400);
        assertThat(emptyQuery.codeText()).isEqualTo("G0101");
    }

    @Test
    void b1_positions_should_expose_frozen_quotas_and_reserved_gray_state() {
        Resp positions = get(rest, port, "/positions", anon());
        assertThat(positions.status()).isEqualTo(200);
        JsonNode data = positions.data();
        assertThat(data.size()).isEqualTo(4);   // 07 §4.3：java/frontend + test/ops 预留灰态
        assertThat(data.get(0).get("code").asText()).isEqualTo("java");
        assertThat(data.get(0).get("questionTarget").asInt()).isEqualTo(500);
        assertThat(data.get(1).get("code").asText()).isEqualTo("frontend");
        assertThat(data.get(1).get("questionTarget").asInt()).isEqualTo(300);
        assertThat(data.get(2).get("code").asText()).isEqualTo("test");
        assertThat(data.get(2).get("questionTarget").asInt()).isZero();   // 预留灰态
        assertThat(data.get(3).get("code").asText()).isEqualTo("ops");
        assertThat(data.get(3).get("questionTarget").asInt()).isZero();   // 预留灰态（rev N4④ 补齐）
    }
}
