package com.interviewlab.learning.it;

import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.api.contract.dto.RouteSnapDTO;
import com.interviewlab.learning.LearningServiceApplication;
import com.interviewlab.learning.entity.LearnRecord;
import com.interviewlab.learning.mapper.LearnRecordMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SRS 复习与路线进度 IT（L14/L15/R1/R2，06 §2 必测 + 契约增补 routesBatch 回归）：
 * 三档评分经 API 全链路、间隔表推进、毕业联动 learn_record；
 * R1/R2 真实路线结构（存在校验 B3103、题目归属、真实 stageId、未开始路线完整分母、
 * bank 降级读回落/写 fail-fast）。
 */
@SpringBootTest(classes = LearningServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("/sql/truncate-learn-tables.sql")
class LearningReviewRouteIT extends LearningITSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private LearnRecordMapper learnRecordMapper;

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
    }

    private static QuestionSnapDTO snap(long id, String title) {
        return new QuestionSnapDTO(id, title, 2, "java", 11L, "集合", 1);
    }

    /** 结构化路线（与 routesBatch 契约同形）：route77=阶段701(301,302)+702(303,304)；route88=阶段881(401)。 */
    private void seedRoutes() {
        BANK.putRoute(new RouteSnapDTO(77L, "Java 后端进阶", List.of(
                new RouteSnapDTO.Stage(701L, "集合与并发", List.of(301L, 302L)),
                new RouteSnapDTO.Stage(702L, "JVM 与调优", List.of(303L, 304L)))));
        BANK.putRoute(new RouteSnapDTO(88L, "前端基础", List.of(
                new RouteSnapDTO.Stage(881L, "HTML 与 CSS", List.of(401L)))));
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @Test
    void l14_l15_srs_full_path_should_advance_intervals_and_graduate() {
        BANK.putSnap(snap(201, "HashMap 底层原理"));

        // 入队：L6 status=2 → stage1 立即到期
        assertThat(send(rest, port, "PUT", "/records/201", user(1),
                Map.of("status", 2)).status()).isEqualTo(200);

        // L14 今日队列：dueCount=1，含 stage
        Resp today = get(rest, port, "/review/today", user(1));
        assertThat(today.status()).isEqualTo(200);
        assertThat(today.data().get("dueCount").asLong()).isEqualTo(1);
        assertThat(today.data().get("items").get(0).get("stage").asInt()).isEqualTo(1);
        assertThat(today.data().get("items").get(0).get("questionId").asLong()).isEqualTo(201);

        // L15 连续「掌握」：间隔表 2/4/7/15/30/60 → 第 7 次毕业
        int[] expectedIntervals = {2, 4, 7, 15, 30, 60};
        for (int i = 0; i < expectedIntervals.length; i++) {
            Resp grade = send(rest, port, "POST", "/review/201/grade", user(1),
                    Map.of("rating", 2));
            assertThat(grade.status()).isEqualTo(200);
            assertThat(grade.data().get("graduated").asBoolean()).isFalse();
            assertThat(grade.data().get("stage").asInt()).isEqualTo(i + 2);
            // nextReviewAt = 今日 + 新阶段间隔（东八区 yyyy-MM-dd HH:mm:ss 前缀断言日期部分）
            String expected = DAY.format(LocalDate.now().plusDays(expectedIntervals[i]));
            assertThat(grade.data().get("nextReviewAt").asText()).startsWith(expected);
        }
        // 第 7 次（stage7 → 毕业）：nextReviewAt=null、graduated=true
        Resp graduate = send(rest, port, "POST", "/review/201/grade", user(1), Map.of("rating", 2));
        assertThat(graduate.data().get("graduated").asBoolean()).isTrue();
        assertThat(graduate.data().get("stage").asInt()).isEqualTo(7);
        assertThat(graduate.data().get("nextReviewAt").isNull()).isTrue();
        // 毕业联动：learn_record.status=1 + learned_at（契约）
        LearnRecord record = learnRecordMapper.selectList(null).get(0);
        assertThat(record.getStatus()).isEqualTo(1);
        assertThat(record.getLearnedAt()).isNotNull();
        // 毕业后再评分 → 404 L3101（无进行中计划）
        Resp afterGrad = send(rest, port, "POST", "/review/201/grade", user(1), Map.of("rating", 2));
        assertThat(afterGrad.status()).isEqualTo(404);
        assertThat(afterGrad.codeText()).isEqualTo("L3101");
    }

    @Test
    void l15_three_branches_should_reset_repeat_and_guard_invalid_rating() {
        BANK.putSnap(snap(201, "HashMap 底层原理"));
        send(rest, port, "PUT", "/records/201", user(1), Map.of("status", 2));

        // rating=1 模糊：stage 不变、重复当前间隔（stage1 → +1 天）
        Resp fuzzy = send(rest, port, "POST", "/review/201/grade", user(1), Map.of("rating", 1));
        assertThat(fuzzy.data().get("stage").asInt()).isEqualTo(1);
        assertThat(fuzzy.data().get("nextReviewAt").asText())
                .startsWith(DAY.format(LocalDate.now().plusDays(1)));
        assertThat(fuzzy.data().get("graduated").asBoolean()).isFalse();

        // rating=2 掌握到 stage2 → 再 rating=0 忘：stage 重置 1 + learn_record.status=2
        send(rest, port, "POST", "/review/201/grade", user(1), Map.of("rating", 2));
        Resp forget = send(rest, port, "POST", "/review/201/grade", user(1), Map.of("rating", 0));
        assertThat(forget.status()).isEqualTo(200);
        assertThat(forget.data().get("stage").asInt()).isEqualTo(1);
        assertThat(forget.data().get("graduated").asBoolean()).isFalse();
        LearnRecord record = learnRecordMapper.selectList(null).get(0);
        assertThat(record.getStatus()).as("忘 → 同步待复习").isEqualTo(2);

        // 非法 rating → 400 L1102；无计划题目 → 404 L3101
        Resp badRating = send(rest, port, "POST", "/review/201/grade", user(1), Map.of("rating", 5));
        assertThat(badRating.status()).isEqualTo(400);
        assertThat(badRating.codeText()).isEqualTo("L1102");
        Resp noPlan = send(rest, port, "POST", "/review/999/grade", user(1), Map.of("rating", 1));
        assertThat(noPlan.status()).isEqualTo(404);
        assertThat(noPlan.codeText()).isEqualTo("L3101");
    }

    @Test
    void r1_r2_should_validate_route_membership_real_stage_and_full_denominator() {
        seedRoutes();

        // R2 非成员题（q999 不在任何路线）→ 404 B3103
        Resp notMember = send(rest, port, "POST", "/routes/77/questions/999/done", user(1), null);
        assertThat(notMember.status()).isEqualTo(404);
        assertThat(notMember.codeText()).isEqualTo("B3103");

        // R2 路线不存在 → 404 B3103
        Resp noRoute = send(rest, port, "POST", "/routes/999/questions/301/done", user(1), null);
        assertThat(noRoute.status()).isEqualTo(404);
        assertThat(noRoute.codeText()).isEqualTo("B3103");

        // R2 标记完成 → 真实 stageId 701（结构归属），幂等
        assertThat(send(rest, port, "POST", "/routes/77/questions/301/done", user(1), null)
                .status()).isEqualTo(200);
        assertThat(send(rest, port, "POST", "/routes/77/questions/301/done", user(1), null)
                .status()).isEqualTo(200);

        // R1：doneCount=1；total=结构全量分母 4（未开始的 302/303/304 计入）；
        // stages=[{701,1,2},{702,0,2}] 真实 stageId
        Resp progress = get(rest, port, "/routes/77/progress", user(1));
        assertThat(progress.status()).isEqualTo(200);
        assertThat(progress.data().get("routeId").asLong()).isEqualTo(77);
        assertThat(progress.data().get("doneCount").asLong()).isEqualTo(1);
        assertThat(progress.data().get("total").asLong()).as("未开始题计入完整分母").isEqualTo(4);
        assertThat(progress.data().get("stages").size()).isEqualTo(2);
        assertThat(progress.data().get("stages").get(0).get("stageId").asLong()).isEqualTo(701);
        assertThat(progress.data().get("stages").get(0).get("doneCount").asLong()).isEqualTo(1);
        assertThat(progress.data().get("stages").get(0).get("total").asLong()).isEqualTo(2);
        assertThat(progress.data().get("stages").get(1).get("stageId").asLong()).isEqualTo(702);
        assertThat(progress.data().get("stages").get(1).get("doneCount").asLong()).isZero();
        assertThat(progress.data().get("stages").get(1).get("total").asLong()).isEqualTo(2);

        // R2 阶段 702 题目（q303）→ stageId 702
        assertThat(send(rest, port, "POST", "/routes/77/questions/303/done", user(1), null)
                .status()).isEqualTo(200);
        progress = get(rest, port, "/routes/77/progress", user(1));
        assertThat(progress.data().get("doneCount").asLong()).isEqualTo(2);
        assertThat(progress.data().get("stages").get(1).get("doneCount").asLong()).isEqualTo(1);

        // 未开始用户：完整分母仍在（user2 全零但 total=4，stages 全量）
        Resp freshUser = get(rest, port, "/routes/77/progress", user(2));
        assertThat(freshUser.data().get("doneCount").asLong()).isZero();
        assertThat(freshUser.data().get("total").asLong()).isEqualTo(4);
        assertThat(freshUser.data().get("stages").get(0).get("total").asLong()).isEqualTo(2);

        // 跨路线冲突：q301 已挂 route77 → 标记 route88（q301 非 88 成员）→ B3103；
        // q401 挂 route88 后再标记 route77 → 既有行跨路线 → B3103
        assertThat(send(rest, port, "POST", "/routes/88/questions/401/done", user(1), null)
                .status()).isEqualTo(200);
        Resp crossA = send(rest, port, "POST", "/routes/88/questions/301/done", user(1), null);
        assertThat(crossA.status()).isEqualTo(404);
        assertThat(crossA.codeText()).isEqualTo("B3103");
        Resp crossB = send(rest, port, "POST", "/routes/77/questions/401/done", user(1), null);
        assertThat(crossB.status()).isEqualTo(404);
        assertThat(crossB.codeText()).isEqualTo("B3103");

        // bank 降级：R1 读路径回落本地已知行（lenient），R2 写路径 fail-fast G5301
        BANK.setDegraded(true);
        Resp degradedRead = get(rest, port, "/routes/77/progress", user(1));
        assertThat(degradedRead.status()).isEqualTo(200);
        assertThat(degradedRead.data().get("total").asLong()).isEqualTo(2); // 本地已知行
        assertThat(degradedRead.data().get("doneCount").asLong()).isEqualTo(2);
        Resp degradedWrite = send(rest, port, "POST", "/routes/77/questions/302/done", user(1), null);
        assertThat(degradedWrite.status()).isEqualTo(503);
        assertThat(degradedWrite.codeText()).isEqualTo("G5301");
    }

    /**
     * R1 doneCount 口径回归（rev-qual F9）：doneCount 只统计<b>当前结构成员</b>内
     * 的 done 行，与 ΣstageDone 恒一致——题目被移出路线结构后，历史 done 行不再
     * 计入（旧实现统计全部 done 行，内容编辑后可出现 doneCount &gt; total 的口径分叉）。
     */
    @Test
    void r1_done_count_must_filter_by_current_structure_membership() {
        seedRoutes();
        assertThat(send(rest, port, "POST", "/routes/77/questions/301/done", user(1), null)
                .status()).isEqualTo(200);
        Resp before = get(rest, port, "/routes/77/progress", user(1));
        assertThat(before.data().get("doneCount").asLong()).isEqualTo(1);

        // 结构改版：q301 被移出路线 77（成员变为 302/303/304），历史 done 行仍在库
        BANK.putRoute(new com.interviewlab.api.contract.dto.RouteSnapDTO(77L, "Java 后端进阶（改版）",
                java.util.List.of(
                        new com.interviewlab.api.contract.dto.RouteSnapDTO.Stage(701L, "集合与并发",
                                java.util.List.of(302L)),
                        new com.interviewlab.api.contract.dto.RouteSnapDTO.Stage(702L, "JVM 与调优",
                                java.util.List.of(303L, 304L)))));

        Resp after = get(rest, port, "/routes/77/progress", user(1));
        assertThat(after.status()).isEqualTo(200);
        // doneCount=0：非结构成员的 done 行不虚增；total=3（改版结构分母）
        assertThat(after.data().get("doneCount").asLong())
                .as("移出结构的 done 行不计入 doneCount").isZero();
        assertThat(after.data().get("total").asLong()).isEqualTo(3);
        // ΣstageDone 与 doneCount 恒一致（两口径无分叉）
        long stageSum = 0;
        for (com.fasterxml.jackson.databind.JsonNode stage : after.data().get("stages")) {
            stageSum += stage.get("doneCount").asLong();
        }
        assertThat(stageSum).as("doneCount 与 ΣstageDone 恒一致").isZero();
    }
}
