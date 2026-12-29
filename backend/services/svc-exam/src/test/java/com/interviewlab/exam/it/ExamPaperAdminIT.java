package com.interviewlab.exam.it;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.PositionSnapDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.exam.ExamServiceApplication;
import com.interviewlab.exam.entity.ExamPaper;
import com.interviewlab.exam.mapper.ExamPaperMapper;
import com.interviewlab.exam.mapper.PaperQuestionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 试卷管理 IT（E10/E11/E12，06 §7 M4 门禁：组卷题源不足边界用例）：
 * 创建即校验题源充足（不足 400 E1101 指明缺口）、B32 short 适配、
 * 岗位经 HTTP 级 positions 桩实时解析（缺失 E1101 / bank 降级 G5301 明确区分）、
 * 快照落行、E11 重抽快照隔离、E12 全生命周期与 E4103 删除保护。
 */
@SpringBootTest(classes = ExamServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-exam-tables.sql")
class ExamPaperAdminIT extends ExamITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private ExamPaperMapper examPaperMapper;

    @Autowired
    private PaperQuestionMapper paperQuestionMapper;

    @MockBean
    private OpsAuditInternalClient opsAuditInternalClient;

    /** HTTP 级 svc-bank 桩（本机等效，JDK HttpServer；真实 Feign 栈打桩）。 */
    private static final StubBankServer BANK = StubBankServer.start();

    @DynamicPropertySource
    static void feignStubUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.openfeign.client.config.bankInternalClient.url",
                () -> "http://127.0.0.1:" + BANK.port());
    }

    private RestTemplate rest;

    @BeforeEach
    void setUp() {
        rest = buildClient();
        BANK.reset();
        // 实时岗位（positions 桩）：1=java 上架、2=frontend 上架
        BANK.setPositions(new PositionSnapDTO(1L, "java", 1), new PositionSnapDTO(2L, "frontend", 1));
        stubAuditOk(opsAuditInternalClient);
    }

    private static QuestionSnapDTO snap(long id, String title, int difficulty, long categoryId, String category) {
        return new QuestionSnapDTO(id, title, difficulty, "java", categoryId, category, 1);
    }

    private static Map<String, Object> config(int duration, List<Map<String, Object>> items) {
        return Map.of("durationMin", duration, "items", items);
    }

    @Test
    void e10_create_should_validate_position_and_structure_with_e1101() {
        BANK.putSnap(snap(1, "题一", 2, 11, "集合"));

        // mode 枚举外 → E1101
        Resp badMode = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "卷", "positionId", 1, "mode", "QUIZ",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(badMode.status()).isEqualTo(400);
        assertThat(badMode.codeText()).isEqualTo("E1101");

        // 时长越界 → E1101
        Resp badDuration = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(3, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(badDuration.status()).isEqualTo(400);
        assertThat(badDuration.codeText()).isEqualTo("E1101");

        // 岗位不存在（positions 实时解析未命中）→ E1101（降级语义明确区分）
        Resp badPosition = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "卷", "positionId", 99, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(badPosition.status()).isEqualTo(400);
        assertThat(badPosition.codeText()).isEqualTo("E1101");
        assertThat(badPosition.body().get("message").asText()).contains("岗位不存在");

        // bank 降级（positions 503）→ 503 G5301（fail-fast 明确，与 E1101 区分）
        BANK.setDegraded(true);
        Resp degraded = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(degraded.status()).isEqualTo(503);
        assertThat(degraded.codeText()).isEqualTo("G5301");
        assertThat(examPaperMapper.selectCount(null)).isZero();
        BANK.setDegraded(false);

        // 非管理员直访 → 403 O2101（服务端二次校验）
        Resp forbidden = send(rest, port, "POST", "/admin/papers", user(1),
                Map.of("name", "卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(forbidden.status()).isEqualTo(403);
        assertThat(forbidden.codeText()).isEqualTo("O2101");
    }

    @Test
    void e10_create_should_fail_with_shortage_detail_when_bank_short() {
        // B32 short=true（M2 适配）：需 3 实 1 → 400 E1101 指明缺口，不落任何行
        BANK.putSnap(snap(1, "仅此一题", 2, 11, "集合"));
        Resp shortResp = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "缺口卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 3)))));
        assertThat(shortResp.status()).isEqualTo(400);
        assertThat(shortResp.codeText()).isEqualTo("E1101");
        assertThat(shortResp.body().get("message").asText()).contains("需 3 实 1");
        assertThat(examPaperMapper.selectCount(null)).isZero();
        assertThat(paperQuestionMapper.selectCount(null)).isZero();

        // bank 降级（B32 抽样 503，fail-fast）→ 503 G5301
        BANK.setDegraded(true);
        Resp degraded = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "降级卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(degraded.status()).isEqualTo(503);
        assertThat(degraded.codeText()).isEqualTo("G5301");
        assertThat(examPaperMapper.selectCount(null)).isZero();
    }

    /**
     * rev-arch F3 跨条目去重补足回归：两条目筛选宇宙重叠且题源恰好充足时，
     * 超量请求 + 本地去重补足不再误报「题源不足」E1101（旧实现逐条目独立抽样，
     * 重叠丢弃后第二条目实收 &lt; count → 假性缺口）；真实缺口仍 400 E1101 指明明细。
     */
    @Test
    void e10_overlapping_items_must_not_report_false_shortage_e1101() {
        // 集合分类恰好 4 题，两条目各需 2（总需求 = 池全量，宇宙完全重叠）
        BANK.putSnapAll(
                snap(1, "题一", 2, 11, "集合"),
                snap(2, "题二", 2, 11, "集合"),
                snap(3, "题三", 2, 11, "集合"),
                snap(4, "题四", 2, 11, "集合"));
        Resp created = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "重叠宇宙卷", "positionId", 1, "mode", "RANDOM",
                        "config", config(60, List.of(
                                Map.of("categoryId", 11, "count", 2),
                                Map.of("categoryId", 11, "count", 2)))));
        assertThat(created.status()).as("题源充足不应误报 E1101: %s", created.body()).isEqualTo(200);
        assertThat(created.data().get("totalCount").asInt()).isEqualTo(4);
        assertThat(paperQuestionMapper.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.interviewlab.exam.entity.PaperQuestion>()
                        .eq(com.interviewlab.exam.entity.PaperQuestion::getPaperId,
                                created.data().get("id").asLong()))).isEqualTo(4);

        // 真实缺口：池 3 题 &lt; 总需求 4 → 400 E1101（第二条目需 2 实 1），不落任何行
        long papersAfterSuccess = examPaperMapper.selectCount(null);
        long questionsAfterSuccess = paperQuestionMapper.selectCount(null);
        BANK.reset();
        BANK.setPositions(new PositionSnapDTO(1L, "java", 1));
        BANK.putSnapAll(
                snap(1, "题一", 2, 11, "集合"),
                snap(2, "题二", 2, 11, "集合"),
                snap(3, "题三", 2, 11, "集合"));
        Resp shortResp = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "真缺口卷", "positionId", 1, "mode", "RANDOM",
                        "config", config(60, List.of(
                                Map.of("categoryId", 11, "count", 2),
                                Map.of("categoryId", 11, "count", 2)))));
        assertThat(shortResp.status()).isEqualTo(400);
        assertThat(shortResp.codeText()).isEqualTo("E1101");
        // 失败路径不落行：卷数/题行数与成功建卷后持平（无半截卷）
        assertThat(examPaperMapper.selectCount(null)).isEqualTo(papersAfterSuccess);
        assertThat(paperQuestionMapper.selectCount(null)).isEqualTo(questionsAfterSuccess);
    }

    @Test
    void e10_create_should_snapshot_questions_and_return_total_count() {
        // 多条目组卷：B32 桩按 categoryId/难度语义过滤（贴近真实逐条目抽样）
        BANK.putSnapAll(
                snap(1, "HashMap 底层", 2, 11, "集合"),
                snap(2, "线程池参数", 3, 11, "集合"),
                snap(3, "TCP 握手", 2, 12, "网络"));
        Resp created = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "Java 后端卷", "positionId", 1, "mode", "RANDOM",
                        "config", config(45,
                                List.of(Map.of("categoryId", 11, "count", 2),
                                        Map.of("categoryId", 12, "count", 1)))));
        assertThat(created.status()).isEqualTo(200);
        long paperId = created.data().get("id").asLong();
        assertThat(created.data().get("totalCount").asInt()).isEqualTo(3);

        // 快照落行（q_title/category_name 继承 B32 快照）
        ExamPaper paper = examPaperMapper.selectById(paperId);
        assertThat(paper.getPositionCode()).isEqualTo("java");
        assertThat(paper.getMode()).isEqualTo("RANDOM");
        assertThat(paper.getTotalCount()).isEqualTo(3);
        assertThat(paper.getDurationMin()).isEqualTo(45);
        assertThat(paperQuestionMapper.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.interviewlab.exam.entity.PaperQuestion>()
                        .eq(com.interviewlab.exam.entity.PaperQuestion::getPaperId, paperId))).isEqualTo(3);
        assertThat(paperQuestionMapper.selectList(null).stream()
                .filter(q -> q.getPaperId() == paperId && "网络".equals(q.getCategoryName())).count())
                .isEqualTo(1);
    }

    @Test
    void e11_regenerate_should_replace_snapshot_set_and_guard_missing_paper() {
        // 建卷：2 题
        BANK.putSnapAll(snap(1, "题一", 2, 11, "集合"), snap(2, "题二", 3, 11, "集合"));
        Resp created = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "重抽卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 2)))));
        long paperId = created.data().get("id").asLong();

        // 重抽：B32 供 3 题但卷配置 count=2 → 重抽仍按配置上限 2（配置决定题量）
        BANK.putSnapAll(snap(1, "题一", 2, 11, "集合"),
                snap(2, "题二", 3, 11, "集合"), snap(4, "题四", 1, 11, "集合"));
        Resp regen = send(rest, port, "POST", "/admin/papers/" + paperId + "/regenerate", admin(), null);
        assertThat(regen.status()).isEqualTo(200);
        assertThat(regen.data().get("questionCount").asInt()).isEqualTo(2);
        assertThat(examPaperMapper.selectById(paperId).getTotalCount()).isEqualTo(2);
        // 快照隔离：paper_question 全为新集合（无孤儿行）
        assertThat(paperQuestionMapper.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.interviewlab.exam.entity.PaperQuestion>()
                        .eq(com.interviewlab.exam.entity.PaperQuestion::getPaperId, paperId))).isEqualTo(2);

        // 不存在 → 404 E3101
        Resp missing = send(rest, port, "POST", "/admin/papers/424242/regenerate", admin(), null);
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("E3101");

        // 重抽题源不足 → E1101 且原题集不动
        BANK.reset();
        BANK.setPositions(new PositionSnapDTO(1L, "java", 1));
        BANK.putSnap(snap(1, "题一", 2, 11, "集合"));
        Resp shortRegen = send(rest, port, "POST", "/admin/papers/" + paperId + "/regenerate", admin(), null);
        assertThat(shortRegen.status()).isEqualTo(400);
        assertThat(shortRegen.codeText()).isEqualTo("E1101");
        assertThat(paperQuestionMapper.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.interviewlab.exam.entity.PaperQuestion>()
                        .eq(com.interviewlab.exam.entity.PaperQuestion::getPaperId, paperId))).isEqualTo(2);
    }

    @Test
    void e12_lifecycle_should_list_update_status_and_guard_delete() {
        // 建卷
        BANK.putSnapAll(snap(1, "题一", 2, 11, "集合"), snap(2, "题二", 2, 11, "集合"));
        Resp created = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "生命周期卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 2)))));
        long paperId = created.data().get("id").asLong();

        // 列表（全状态）+ E1 用户面（仅上架）
        Resp adminList = get(rest, port, "/admin/papers?page=1&size=10", admin());
        assertThat(adminList.status()).isEqualTo(200);
        assertThat(adminList.data().get("total").asLong()).isEqualTo(1);
        Resp userList = get(rest, port, "/papers?page=1&size=10", user(1));
        assertThat(userList.data().get("total").asLong()).isEqualTo(1);
        assertThat(userList.data().get("list").get(0).get("positionCode").asText()).isEqualTo("java");

        // 下架 → 用户面不可见
        Resp offShelf = send(rest, port, "PUT", "/admin/papers/" + paperId + "/status?status=0",
                admin(), null);
        assertThat(offShelf.status()).isEqualTo(200);
        assertThat(get(rest, port, "/papers?page=1&size=10", user(1)).data().get("total").asLong())
                .isZero();
        // status 越界 → G0101（Bean Validation @Min/@Max）
        Resp badStatus = send(rest, port, "PUT", "/admin/papers/" + paperId + "/status?status=2",
                admin(), null);
        assertThat(badStatus.status()).isEqualTo(400);
        assertThat(badStatus.codeText()).isEqualTo("G0101");
        // 重新上架
        assertThat(send(rest, port, "PUT", "/admin/papers/" + paperId + "/status?status=1",
                admin(), null).status()).isEqualTo(200);

        // 编辑（改名 + 重抽 1 题）
        BANK.putSnap(snap(1, "题一", 2, 11, "集合"));
        Resp updated = send(rest, port, "PUT", "/admin/papers/" + paperId, admin(),
                Map.of("name", "改名卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(90, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(updated.status()).isEqualTo(200);
        ExamPaper paper = examPaperMapper.selectById(paperId);
        assertThat(paper.getName()).isEqualTo("改名卷");
        assertThat(paper.getDurationMin()).isEqualTo(90);
        assertThat(paper.getTotalCount()).isEqualTo(1);

        // E4103 删除保护：已有 attempt 引用 → 409（可下架替代）
        Resp attemptStart = send(rest, port, "POST", "/papers/" + paperId + "/attempts", user(1), null);
        assertThat(attemptStart.status()).as("开考铺底应成功: %s", attemptStart.body()).isEqualTo(200);
        Resp deleteReferenced = delete(rest, port, "/admin/papers/" + paperId, admin());
        assertThat(deleteReferenced.status()).isEqualTo(409);
        assertThat(deleteReferenced.codeText()).isEqualTo("E4103");
        assertThat(examPaperMapper.selectCount(null)).isEqualTo(1);

        // 无引用删除 → 200；不存在 → 404 E3101
        BANK.putSnap(snap(5, "另一题", 1, 11, "集合"));
        Resp freshPaper = send(rest, port, "POST", "/admin/papers", admin(),
                Map.of("name", "无引用卷", "positionId", 1, "mode", "CUSTOM",
                        "config", config(60, List.of(Map.of("categoryId", 11, "count", 1)))));
        assertThat(freshPaper.status()).isEqualTo(200);
        long freshId = freshPaper.data().get("id").asLong();
        assertThat(delete(rest, port, "/admin/papers/" + freshId, admin()).status()).isEqualTo(200);
        assertThat(delete(rest, port, "/admin/papers/" + freshId, admin()).status()).isEqualTo(404);
        assertThat(examPaperMapper.selectCount(null)).isEqualTo(1); // 仅剩有引用卷
    }
}
