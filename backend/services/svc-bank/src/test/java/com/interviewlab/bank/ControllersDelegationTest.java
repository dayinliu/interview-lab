package com.interviewlab.bank;

import com.interviewlab.bank.admin.AdminGuard;
import com.interviewlab.bank.admin.ImportAdminController;
import com.interviewlab.bank.admin.QcAdminController;
import com.interviewlab.bank.admin.QuestionAdminController;
import com.interviewlab.bank.admin.RouteCollectionAdminController;
import com.interviewlab.bank.admin.TaxonomyAdminController;
import com.interviewlab.bank.controller.BankQueryController;
import com.interviewlab.bank.controller.HttpRequests;
import com.interviewlab.bank.dto.AddedVO;
import com.interviewlab.bank.dto.ImportResultVO;
import com.interviewlab.bank.dto.PositionVO;
import com.interviewlab.bank.dto.QuestionIdsReq;
import com.interviewlab.bank.dto.QuestionSaveReq;
import com.interviewlab.bank.dto.QcHandleReq;
import com.interviewlab.bank.dto.PositionSaveReq;
import com.interviewlab.bank.dto.CategorySaveReq;
import com.interviewlab.bank.dto.KnowledgeSaveReq;
import com.interviewlab.bank.dto.TagSaveReq;
import com.interviewlab.bank.dto.RouteSaveReq;
import com.interviewlab.bank.dto.RouteStageSaveReq;
import com.interviewlab.bank.dto.CollectionSaveReq;
import com.interviewlab.bank.internal.BankInternalController;
import com.interviewlab.bank.service.BankInternalService;
import com.interviewlab.bank.service.ImportService;
import com.interviewlab.bank.service.QcIssueService;
import com.interviewlab.bank.service.QuestionAdminService;
import com.interviewlab.bank.service.QuestionQueryService;
import com.interviewlab.bank.service.RouteCollectionService;
import com.interviewlab.bank.service.TaxonomyService;
import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartHttpServletRequest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Controller 编排层全量委托与权限守卫单测（03 §1：controller 只做参数校验与编排；
 * 05 §2 服务端二次校验双保险 O2101）。
 */
class ControllersDelegationTest {

    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    private static final UserPrincipal ADMIN = new UserPrincipal(9L, "admin", "ADMIN");
    private static final UserPrincipal USER = new UserPrincipal(1L, "alice", "USER");

    // ==================== AdminGuard ====================

    @Test
    void admin_guard_should_reject_anonymous_and_non_admin_with_o2101() {
        assertThatThrownBy(() -> AdminGuard.requireAdmin())
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.O2101);
        UserContext.set(USER);
        assertThatThrownBy(() -> AdminGuard.requireAdmin())
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.O2101);
        UserContext.set(ADMIN);
        assertThat(AdminGuard.requireAdmin()).isEqualTo(ADMIN);
    }

    // ==================== B1~B11 查询面委托 ====================

    @Test
    void query_controller_should_delegate_all_anonymous_endpoints() {
        TaxonomyService taxonomy = mock(TaxonomyService.class);
        QuestionQueryService query = mock(QuestionQueryService.class);
        RouteCollectionService routeCollection = mock(RouteCollectionService.class);
        BankQueryController controller = new BankQueryController(taxonomy, query, routeCollection);

        when(taxonomy.listPositions()).thenReturn(List.of(new PositionVO(1L, "java", "Java",
                null, null, 0, 500, 1)));
        assertThat(controller.positions().getData()).hasSize(1);

        when(taxonomy.listCategories("java")).thenReturn(List.of());
        assertThat(controller.categories("java").getData()).isNotNull();
        verify(taxonomy).listCategories("java");

        assertThat(controller.knowledgeTree("java", "collections").getData())
                .isEqualTo(taxonomy.knowledgeTree("java", "collections"));

        when(query.page(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(null);
        controller.questions(new PageReq(1, 20), "java", "collections", "hashmap", "高频",
                "阿里巴巴", 2, 2, "-createdAt");
        verify(query).page(any(), any(), any(), any(), any(), any(), any(), any(), any());

        when(query.random(5, "java", null, null)).thenReturn(List.of());
        assertThat(controller.random(5, "java", null, null).getData()).isEmpty();

        when(query.search(org.mockito.ArgumentMatchers.eq("树化"), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.any())).thenReturn(null);
        controller.search("树化", null, new PageReq(1, 20));
        verify(query).search(org.mockito.ArgumentMatchers.eq("树化"), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.any());

        controller.routes("java");
        verify(routeCollection).listRoutes("java");
        controller.routeDetail("java-sprint-30");
        verify(routeCollection).routeDetail("java-sprint-30");
        controller.collections("java");
        verify(routeCollection).listCollections("java");
        controller.collectionDetail("concurrent-hot");
        verify(routeCollection).collectionDetail("concurrent-hot");
    }

    // ==================== B12~B17 委托 ====================

    @Test
    void question_admin_controller_should_delegate_and_require_admin() {
        QuestionAdminService service = mock(QuestionAdminService.class);
        QuestionAdminController controller = new QuestionAdminController(service);
        UserContext.set(ADMIN);

        controller.page(new PageReq(1, 20), "kw", "java", "collections", 2, 0);
        verify(service).adminPage(any(), any(), any(), any(), any(), any());

        controller.detail(5L);
        verify(service).adminDetail(5L);

        QuestionSaveReq req = new QuestionSaveReq("java", "collections", "hashmap", "t", null,
                "qa", "da", null, null, null, List.of(), null, null, 2, 2, null, null, 0);
        when(service.create(any(), any(), any())).thenReturn(42L);
        Result<Map<String, Long>> created = controller.create(req, new org.springframework.mock.web.MockHttpServletRequest());
        assertThat(created.getData().get("id")).isEqualTo(42L);

        controller.update(5L, req, new org.springframework.mock.web.MockHttpServletRequest());
        verify(service).update(org.mockito.ArgumentMatchers.eq(5L), org.mockito.ArgumentMatchers.eq(req), org.mockito.ArgumentMatchers.eq(ADMIN), org.mockito.ArgumentMatchers.any());
        controller.updateStatus(5L, 1, new org.springframework.mock.web.MockHttpServletRequest());
        verify(service).updateStatus(org.mockito.ArgumentMatchers.eq(5L), org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq(ADMIN), org.mockito.ArgumentMatchers.any());
        controller.delete(5L, new org.springframework.mock.web.MockHttpServletRequest());
        verify(service).delete(org.mockito.ArgumentMatchers.eq(5L), org.mockito.ArgumentMatchers.eq(ADMIN), org.mockito.ArgumentMatchers.any());
    }

    // ==================== B18~B20 委托 ====================

    @Test
    void import_controller_should_read_files_from_both_field_names() {
        ImportService service = mock(ImportService.class);
        com.interviewlab.bank.integration.BankAuditReporter audit = mock(com.interviewlab.bank.integration.BankAuditReporter.class);
        ImportAdminController controller = new ImportAdminController(service, audit);
        UserContext.set(ADMIN);

        MockMultipartHttpServletRequest request = new MockMultipartHttpServletRequest();
        request.addFile(new org.springframework.mock.web.MockMultipartFile("files[]", "a.json",
                "application/json", "{}".getBytes()));
        when(service.importFiles(any(), anyBoolean(), any())).thenReturn(
                new ImportResultVO(1L, 1, 1, 0, 0, List.of()));
        Result<ImportResultVO> result = controller.importQuestions(request, true,
                new org.springframework.mock.web.MockHttpServletRequest());
        assertThat(result.getData().fileCount()).isEqualTo(1);
        verify(service).importFiles(any(), org.mockito.ArgumentMatchers.eq(true), any());
        // rev N2：导入为管理写操作，完成后异步归口审计 IMPORT_RUN
        verify(audit).reportAsync(org.mockito.ArgumentMatchers.eq(ADMIN),
                org.mockito.ArgumentMatchers.eq("IMPORT_RUN"),
                org.mockito.ArgumentMatchers.eq("import_batch"),
                org.mockito.ArgumentMatchers.eq(1L), any(), any());

        MockMultipartHttpServletRequest bare = new MockMultipartHttpServletRequest();
        bare.addFile(new org.springframework.mock.web.MockMultipartFile("files", "b.json",
                "application/json", "{}".getBytes()));
        controller.importQuestions(bare, false, new org.springframework.mock.web.MockHttpServletRequest());
        verify(service).importFiles(any(), org.mockito.ArgumentMatchers.eq(false), any());

        // 无文件 → G0101
        Result<ImportResultVO> empty = controller.importQuestions(
                new MockMultipartHttpServletRequest(), false,
                new org.springframework.mock.web.MockHttpServletRequest());
        assertThat(empty.getCode()).isEqualTo(ErrorCode.G0101.getCode());
    }

    // ==================== B21/B22 与 B23~B30 委托 ====================

    @Test
    void qc_and_taxonomy_and_route_admin_controllers_should_delegate() {
        QcIssueService qc = mock(QcIssueService.class);
        com.interviewlab.bank.integration.BankAuditReporter audit = mock(com.interviewlab.bank.integration.BankAuditReporter.class);
        QcAdminController qcController = new QcAdminController(qc, audit);
        UserContext.set(ADMIN);
        qcController.issues(new PageReq(1, 20), 2, 0, "R05");
        verify(qc).page(any(), any(), any(), any());
        qcController.handle(5L, new QcHandleReq(1), new org.springframework.mock.web.MockHttpServletRequest());
        verify(qc).handle(org.mockito.ArgumentMatchers.eq(5L), org.mockito.ArgumentMatchers.eq(new QcHandleReq(1)), org.mockito.ArgumentMatchers.eq(ADMIN.userId()));
        verify(audit).reportAsync(org.mockito.ArgumentMatchers.eq(ADMIN),
                org.mockito.ArgumentMatchers.eq("QC_HANDLE"),
                org.mockito.ArgumentMatchers.eq("qc_issue"),
                org.mockito.ArgumentMatchers.eq(5L), any(), any());

        TaxonomyService taxonomy = mock(TaxonomyService.class);
        TaxonomyAdminController taxonomyController = new TaxonomyAdminController(taxonomy, audit);
        when(taxonomy.createPosition(any())).thenReturn(3L);
        assertThat(taxonomyController.createPosition(new PositionSaveReq("qa", "Q", null, null, 0, 0),
                new org.springframework.mock.web.MockHttpServletRequest()).getData().get("id")).isEqualTo(3L);
        verify(audit).reportAsync(org.mockito.ArgumentMatchers.eq(ADMIN),
                org.mockito.ArgumentMatchers.eq("POSITION_CREATE"),
                org.mockito.ArgumentMatchers.eq("position"), org.mockito.ArgumentMatchers.eq(3L), any(), any());
        taxonomyController.updatePosition(1L, new PositionSaveReq("java", "Java", null, null, 500, 0),
                new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).updatePosition(org.mockito.ArgumentMatchers.eq(1L), any());
        taxonomyController.updatePositionStatus(1L, 0, new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).updatePositionStatus(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(0));
        when(taxonomy.createCategory(org.mockito.ArgumentMatchers.eq(1L), any())).thenReturn(11L);
        assertThat(taxonomyController.createCategory(new CategorySaveReq(1L, "名", "slug",
                null, null, 0, 0), new org.springframework.mock.web.MockHttpServletRequest())
                .getData().get("id")).isEqualTo(11L);
        taxonomyController.updateCategory(11L, new CategorySaveReq(1L, "名", "slug", null, null, 0, 0),
                new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).updateCategory(org.mockito.ArgumentMatchers.eq(11L), any());
        taxonomyController.updateCategoryStatus(11L, 1, new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).updateCategoryStatus(org.mockito.ArgumentMatchers.eq(11L), org.mockito.ArgumentMatchers.eq(1));
        taxonomyController.deleteCategory(11L, new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).deleteCategory(org.mockito.ArgumentMatchers.eq(11L));
        when(taxonomy.createKnowledge(any())).thenReturn(105L);
        assertThat(taxonomyController.createKnowledge(new KnowledgeSaveReq(1L, 10L, 0L, "名",
                "slug", 0, 0), new org.springframework.mock.web.MockHttpServletRequest())
                .getData().get("id")).isEqualTo(105L);
        taxonomyController.updateKnowledge(105L, new KnowledgeSaveReq(1L, 10L, 0L, "名", "slug", 0, 0),
                new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).updateKnowledge(org.mockito.ArgumentMatchers.eq(105L), any());
        taxonomyController.deleteKnowledge(105L, new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).deleteKnowledge(org.mockito.ArgumentMatchers.eq(105L));
        when(taxonomy.createTag(any())).thenReturn(1L);
        assertThat(taxonomyController.createTag(new TagSaveReq(1L, "阿里巴巴", "enterprise", 0),
                new org.springframework.mock.web.MockHttpServletRequest()).getData().get("id")).isEqualTo(1L);
        taxonomyController.updateTag(1L, new TagSaveReq(1L, "阿里巴巴", "enterprise", 0),
                new org.springframework.mock.web.MockHttpServletRequest());
        verify(taxonomy).updateTag(org.mockito.ArgumentMatchers.eq(1L), any());
        taxonomyController.tags("enterprise", "java");
        verify(taxonomy).listTags("enterprise", "java");

        RouteCollectionService rc = mock(RouteCollectionService.class);
        RouteCollectionAdminController rcController = new RouteCollectionAdminController(rc, audit);
        when(rc.createRoute(any())).thenReturn(1L);
        assertThat(rcController.createRoute(new RouteSaveReq(1L, "n", "slug", null, 2, 30,
                null, 0), new org.springframework.mock.web.MockHttpServletRequest())
                .getData().get("id")).isEqualTo(1L);
        rcController.updateRoute(1L, new RouteSaveReq(1L, "n", "slug", null, 2, 30, null, 0),
                new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).updateRoute(org.mockito.ArgumentMatchers.eq(1L), any());
        rcController.updateRouteStatus(1L, 1, new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).updateRouteStatus(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(1));
        when(rc.createStage(org.mockito.ArgumentMatchers.eq(1L), any())).thenReturn(2L);
        assertThat(rcController.createStage(1L, new RouteStageSaveReq("n", null, null, 0),
                new org.springframework.mock.web.MockHttpServletRequest()).getData().get("id")).isEqualTo(2L);
        rcController.updateStage(2L, new RouteStageSaveReq("n", null, null, 0),
                new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).updateStage(org.mockito.ArgumentMatchers.eq(2L), any());
        rcController.deleteStage(2L, new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).deleteStage(org.mockito.ArgumentMatchers.eq(2L));
        when(rc.addStageItems(org.mockito.ArgumentMatchers.eq(2L), any())).thenReturn(new AddedVO(1));
        assertThat(rcController.addStageItems(2L, new QuestionIdsReq(List.of(1L)),
                new org.springframework.mock.web.MockHttpServletRequest()).getData().added()).isEqualTo(1);
        rcController.deleteStageItem(3L, new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).deleteStageItem(org.mockito.ArgumentMatchers.eq(3L));
        when(rc.createCollection(any())).thenReturn(4L);
        assertThat(rcController.createCollection(new CollectionSaveReq(1L, "n", "slug", null, 0),
                new org.springframework.mock.web.MockHttpServletRequest()).getData().get("id")).isEqualTo(4L);
        rcController.updateCollection(4L, new CollectionSaveReq(1L, "n", "slug", null, 0),
                new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).updateCollection(org.mockito.ArgumentMatchers.eq(4L), any());
        rcController.updateCollectionStatus(4L, 1, new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).updateCollectionStatus(org.mockito.ArgumentMatchers.eq(4L), org.mockito.ArgumentMatchers.eq(1));
        when(rc.addCollectionItems(org.mockito.ArgumentMatchers.eq(4L), any())).thenReturn(new AddedVO(2));
        assertThat(rcController.addCollectionItems(4L, new QuestionIdsReq(List.of(1L)),
                new org.springframework.mock.web.MockHttpServletRequest()).getData().added()).isEqualTo(2);
        rcController.deleteCollectionItem(5L, new org.springframework.mock.web.MockHttpServletRequest());
        verify(rc).deleteCollectionItem(org.mockito.ArgumentMatchers.eq(5L));
    }

    // ==================== B31~B34 委托 ====================

    @Test
    void internal_controller_should_delegate() {
        BankInternalService service = mock(BankInternalService.class);
        BankInternalController controller = new BankInternalController(service);
        controller.questionsBatch("1,2");
        verify(service).questionsBatch("1,2");
        when(service.questionsSample("java", 11L, 2, 5))
                .thenReturn(new BankInternalService.SampleResult(List.of(), false));
        controller.questionsSample("java", 11L, 2, 5);
        verify(service).questionsSample("java", 11L, 2, 5);
        controller.statsSummary();
        verify(service).statsSummary();
        controller.statsTrend(30);
        verify(service).statsTrend(30);
    }

    // ==================== HttpRequests 工具 ====================

    @Test
    void http_requests_should_parse_last_xff_hop_and_ua() {
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        assertThat(HttpRequests.clientIp(request)).isEqualTo(request.getRemoteAddr());
        request.addHeader("X-Forwarded-For", "203.0.113.9, 198.51.100.2");
        assertThat(HttpRequests.clientIp(request)).isEqualTo("198.51.100.2");
        // 独立请求：末跳非法格式 → null（位置未知降级）；合法私网末跳照常解析
        var bogus = new org.springframework.mock.web.MockHttpServletRequest();
        bogus.addHeader("X-Forwarded-For", "bogus-not-an-ip");
        assertThat(HttpRequests.clientIp(bogus)).isNull();
        var privateLast = new org.springframework.mock.web.MockHttpServletRequest();
        privateLast.addHeader("X-Forwarded-For", "203.0.113.9, 10.0.0.1");
        assertThat(HttpRequests.clientIp(privateLast)).isEqualTo("10.0.0.1");
        request.addHeader("User-Agent", "JUnit");
        assertThat(HttpRequests.userAgent(request)).isEqualTo("JUnit");
    }
}
