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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 体系与路线/题单 IT（B1~B3 树形、B23~B26 管理面、B27~B30 内容管理、B8~B11 用户面）：
 * 唯一键冲突 B4105、删除保护 B4103、树组装 level、题目批量追加 added 去重。
 */
@SpringBootTest(classes = BankServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql({"/sql/truncate-bank-tables.sql", "/sql/seed-bank-taxonomy.sql"})
class BankTaxonomyRouteIT extends BankITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private com.interviewlab.bank.mapper.QuestionMapper questionMapper;

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
    }

    /** 铺底：导入带企业标签的样例并上架（供路线/题单条目与 B4 计数位使用）。 */
    private long publishOne() throws Exception {
        importFiles(rest, port,
                Map.of("java-concurrent-extra.json", sample("java-concurrent-extra.json")), false);
        long id = questionMapper.selectList(null).get(0).getId();
        assertThat(send(rest, port, "PUT", "/admin/questions/" + id + "/status?status=1",
                admin(), null).status()).isEqualTo(200);
        return id;
    }

    @Test
    void b23_position_admin_should_guard_duplicate_code_and_status_param() {
        // 建岗位 → {id}；重复 code → 409 B4105
        Resp created = send(rest, port, "POST", "/admin/positions", admin(),
                Map.of("code", "go", "name", "Go 后端", "questionTarget", 50));
        assertThat(created.status()).isEqualTo(200);
        long goId = created.data().get("id").asLong();
        Resp duplicate = send(rest, port, "POST", "/admin/positions", admin(),
                Map.of("code", "go", "name", "重复岗位"));
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.codeText()).isEqualTo("B4105");
        // 非法状态参数 → G0101（@Min(0)@Max(1) Bean Validation）
        Resp badStatus = send(rest, port, "PUT", "/admin/positions/" + goId + "/status?status=2",
                admin(), null);
        assertThat(badStatus.status()).isEqualTo(400);
        assertThat(badStatus.codeText()).isEqualTo("G0101");
        // 编辑不存在 → 404 B3102
        Resp missing = send(rest, port, "PUT", "/admin/positions/424242", admin(),
                Map.of("code", "x", "name", "y"));
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("B3102");
    }

    @Test
    void b24_category_admin_should_enforce_unique_and_delete_protection() throws Exception {
        publishOne();
        // 建分类 → slug 唯一 B4105；重名 B4105（uk_position_name）
        Resp created = send(rest, port, "POST", "/admin/categories", admin(),
                Map.of("positionId", 1, "name", "新分类", "slug", "new-cat", "questionTarget", 10));
        assertThat(created.status()).isEqualTo(200);
        long catId = created.data().get("id").asLong();
        Resp dupSlug = send(rest, port, "POST", "/admin/categories", admin(),
                Map.of("positionId", 1, "name", "另一个", "slug", "new-cat"));
        assertThat(dupSlug.status()).isEqualTo(409);
        assertThat(dupSlug.codeText()).isEqualTo("B4105");
        // 有题目分类禁删 → 409 B4103（publishOne 导入的 3 题挂在 concurrent=12）；
        // 空分类可删；缺失 404 B3102
        Resp deleteWithQuestions = delete(rest, port, "/admin/categories/12", admin());
        assertThat(deleteWithQuestions.status()).isEqualTo(409);
        assertThat(deleteWithQuestions.codeText()).isEqualTo("B4103");
        assertThat(delete(rest, port, "/admin/categories/" + catId, admin()).status()).isEqualTo(200);
        assertThat(delete(rest, port, "/admin/categories/424242", admin()).status()).isEqualTo(404);
    }

    @Test
    void b25_b3_knowledge_tree_should_build_two_levels_and_reroot_children() {
        // 建根 + 子节点 → B3 树 level 1/2
        Resp root = send(rest, port, "POST", "/admin/knowledge", admin(),
                Map.of("positionId", 1, "categoryId", 11, "parentId", 0, "name", "新根",
                        "slug", "new-root", "targetCount", 5));
        assertThat(root.status()).isEqualTo(200);
        long rootId = root.data().get("id").asLong();
        Resp child = send(rest, port, "POST", "/admin/knowledge", admin(),
                Map.of("positionId", 1, "categoryId", 11, "parentId", rootId, "name", "子节点",
                        "slug", "new-child"));
        assertThat(child.status()).isEqualTo(200);
        Resp tree = get(rest, port, "/knowledge/tree?position=java&category=collections", anon());
        assertThat(tree.status()).isEqualTo(200);
        JsonNode nodes = tree.data();
        JsonNode newNode = null;
        for (JsonNode node : nodes) {
            if (node.get("id").asLong() == rootId) {
                newNode = node;
            }
        }
        assertThat(newNode).isNotNull();
        assertThat(newNode.get("level").asInt()).isEqualTo(1);
        assertThat(newNode.get("children").get(0).get("level").asInt()).isEqualTo(2);
        // 父删除 → 子节点重挂为根（防孤儿）
        assertThat(delete(rest, port, "/admin/knowledge/" + rootId, admin()).status()).isEqualTo(200);
        Resp treeAfter = get(rest, port, "/knowledge/tree?position=java&category=collections", anon());
        boolean childIsRoot = false;
        for (JsonNode node : treeAfter.data()) {
            if (node.get("slug").asText().equals("new-child")) {
                childIsRoot = true;
            }
        }
        assertThat(childIsRoot).isTrue();
        // 非法父节点（跨分类）→ B3102
        Resp badParent = send(rest, port, "POST", "/admin/knowledge", admin(),
                Map.of("positionId", 1, "categoryId", 12, "parentId", 102, "name", "错挂",
                        "slug", "bad-parent"));
        assertThat(badParent.status()).isEqualTo(404);
        assertThat(badParent.codeText()).isEqualTo("B3102");
    }

    @Test
    void b26_tags_admin_should_guard_duplicate_and_filter_list() {
        Resp created = send(rest, port, "POST", "/admin/tags", admin(),
                Map.of("positionId", 1, "name", "快手", "type", "enterprise"));
        assertThat(created.status()).isEqualTo(200);
        Resp duplicate = send(rest, port, "POST", "/admin/tags", admin(),
                Map.of("positionId", 1, "name", "快手", "type", "enterprise"));
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.codeText()).isEqualTo("B4105");
        Resp list = get(rest, port, "/admin/tags?type=enterprise&position=java", admin());
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.data().size()).isEqualTo(4);   // seed 3 + 新建 1
    }

    @Test
    void b27_b29_route_admin_and_stage_items_should_work() throws Exception {
        long questionId = publishOne();
        // 建路线 → slug 唯一 B4105
        Resp route = send(rest, port, "POST", "/admin/routes", admin(),
                Map.of("positionId", 1, "name", "新路线", "slug", "new-route", "level", 1,
                        "estDays", 14));
        assertThat(route.status()).isEqualTo(200);
        long routeId = route.data().get("id").asLong();
        Resp dupRoute = send(rest, port, "POST", "/admin/routes", admin(),
                Map.of("positionId", 1, "name", "重复", "slug", "java-sprint-30"));
        assertThat(dupRoute.status()).isEqualTo(409);
        assertThat(dupRoute.codeText()).isEqualTo("B4105");
        // 阶段 → 题目追加 {added}；重复追加去重
        Resp stage = send(rest, port, "POST", "/admin/routes/" + routeId + "/stages", admin(),
                Map.of("name", "阶段一", "goal", "完成全部题目"));
        long stageId = stage.data().get("id").asLong();
        Resp added = send(rest, port, "POST", "/admin/routes/stages/" + stageId + "/items",
                admin(), Map.of("questionIds", List.of(questionId, questionId)));
        assertThat(added.data().get("added").asInt()).isEqualTo(1);
        Resp reAdded = send(rest, port, "POST", "/admin/routes/stages/" + stageId + "/items",
                admin(), Map.of("questionIds", List.of(questionId)));
        assertThat(reAdded.data().get("added").asInt()).isZero();
        // 不存在题目 → B3101
        Resp badQuestion = send(rest, port, "POST", "/admin/routes/stages/" + stageId + "/items",
                admin(), Map.of("questionIds", List.of(424242)));
        assertThat(badQuestion.status()).isEqualTo(404);
        assertThat(badQuestion.codeText()).isEqualTo("B3101");
        // B9 用户面详情（仅上架题渲染）
        Resp detail = get(rest, port, "/routes/new-route", anon());
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.data().get("stages").get(0).get("items").size()).isEqualTo(1);
        assertThat(detail.data().get("route").get("questionCount").asLong()).isEqualTo(1);
        Resp unknownRoute = get(rest, port, "/routes/ghost", anon());
        assertThat(unknownRoute.status()).isEqualTo(404);
        assertThat(unknownRoute.codeText()).isEqualTo("B3103");
        // B8 列表计数位
        Resp routes = get(rest, port, "/routes?position=java", anon());
        assertThat(routes.data().size()).isEqualTo(2);   // seed + 新建
        // 删条目 → 详情 items 清空
        org.springframework.jdbc.core.JdbcTemplate jdbc = jdbcTemplate();
        Long id = jdbc.queryForObject(
                "SELECT id FROM route_stage_item WHERE stage_id = ?", Long.class, stageId);
        assertThat(delete(rest, port, "/admin/routes/stages/items/" + id, admin())
                .status()).isEqualTo(200);
        assertThat(get(rest, port, "/routes/new-route", anon())
                .data().get("stages").get(0).get("items").size()).isZero();
    }

    @Test
    void b30_collections_admin_and_b11_user_view_should_work() throws Exception {
        long questionId = publishOne();
        Resp collection = send(rest, port, "POST", "/admin/collections", admin(),
                Map.of("positionId", 1, "name", "新题单", "slug", "new-collection"));
        assertThat(collection.status()).isEqualTo(200);
        long collectionId = collection.data().get("id").asLong();
        Resp added = send(rest, port, "POST", "/admin/collections/" + collectionId + "/items",
                admin(), Map.of("questionIds", List.of(questionId)));
        assertThat(added.data().get("added").asInt()).isEqualTo(1);
        // B10/B11
        Resp list = get(rest, port, "/collections?position=java", anon());
        assertThat(list.data().size()).isEqualTo(2);
        Resp detail = get(rest, port, "/collections/new-collection", anon());
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.data().get("items").size()).isEqualTo(1);
        assertThat(detail.data().get("collection").get("questionCount").asLong()).isEqualTo(1);
        Resp unknown = get(rest, port, "/collections/ghost", anon());
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.codeText()).isEqualTo("B3103");
        // B4 企业标签筛选（synchronized 升级题挂「字节跳动」）
        Resp byTag = get(rest, port, "/questions?page=1&size=10&enterpriseTag=" +
                java.net.URLEncoder.encode("字节跳动", java.nio.charset.StandardCharsets.UTF_8),
                anon());
        assertThat(byTag.status()).isEqualTo(200);
        assertThat(byTag.data().get("total").asLong()).isEqualTo(1);
    }

    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate() {
        return context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
    }

    @Autowired
    private org.springframework.context.ApplicationContext context;
}
