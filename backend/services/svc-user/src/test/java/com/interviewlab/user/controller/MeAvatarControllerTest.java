package com.interviewlab.user.controller;

import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.GlobalExceptionHandler;
import com.interviewlab.user.dto.AvatarImageVO;
import com.interviewlab.user.dto.MeVO;
import com.interviewlab.user.service.AvatarService;
import com.interviewlab.user.service.MeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 头像接口控制器层（v2 头像接口增量）：multipart 入口、鉴权（匿名 401 G0201）、
 * GET Cache-Control: no-store、multipart 边界 400 G0101（本控制器局部处理，不落兜底 500）。
 */
class MeAvatarControllerTest {

    private MeService meService;
    private AvatarService avatarService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        meService = Mockito.mock(MeService.class);
        avatarService = Mockito.mock(AvatarService.class);
        mvc = MockMvcBuilders.standaloneSetup(new MeController(meService, avatarService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private static void loginAs(long userId) {
        UserContext.set(new UserPrincipal(userId, "alice", "USER"));
    }

    private MeVO meVO(String avatar) {
        return new MeVO(7L, "alice", "Alice", "USER", avatar,
                LocalDateTime.of(2026, 1, 1, 9, 0), LocalDateTime.of(2026, 12, 28, 8, 30));
    }

    // ==================== POST /me/avatar ====================

    @Test
    void upload_should_delegate_to_service_and_return_mevo() throws Exception {
        loginAs(7L);
        given(avatarService.upload(eq(7L), Mockito.any(org.springframework.web.multipart.MultipartFile.class)))
                .willReturn(meVO("/api/user/me/avatar?v=1"));

        mvc.perform(multipart("/me/avatar")
                        .file(new MockMultipartFile("file", "avatar.jpg", "image/jpeg", new byte[]{1, 2, 3})))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.avatar").value("/api/user/me/avatar?v=1"));
    }

    @Test
    void upload_should_reject_anonymous_401_g0201() throws Exception {
        // 未装配 UserContext（直连绕过网关）→ 401 G0201，与 A5~A7 未认证语义一致
        mvc.perform(multipart("/me/avatar")
                        .file(new MockMultipartFile("file", "avatar.jpg", "image/jpeg", new byte[]{1})))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("G0201"));
    }

    @Test
    void upload_without_file_part_should_be_400_g0101_local_handler() throws Exception {
        loginAs(7L);
        // multipart 但缺 file 字段 → MissingServletRequestPartException → 本控制器局部 G0101
        mvc.perform(multipart("/me/avatar"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("G0101"));
    }

    @Test
    void multipart_boundary_handler_should_map_to_400_g0101() {
        // 容器层越限（MaxUploadSizeExceededException）等 multipart 异常映射：400 G0101，不落兜底 500
        ResponseEntity<com.interviewlab.common.web.Result<Object>> resp =
                new MeController(meService, avatarService).avatarMultipartBoundary();
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().getCode()).isEqualTo("G0101");
    }

    // ==================== GET /me/avatar ====================

    @Test
    void image_should_return_no_store_cache_control_and_bare_base64() throws Exception {
        loginAs(7L);
        given(avatarService.image(7L)).willReturn(new AvatarImageVO("AAAA"));

        mvc.perform(get("/me/avatar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.imageBase64").value("AAAA"))
                .andExpect(mvcResult ->
                        assertThat(mvcResult.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
                                .as("GET 头像必须 no-store").contains("no-store"));
    }

    @Test
    void image_should_return_null_data_when_no_avatar() throws Exception {
        loginAs(7L);
        given(avatarService.image(7L)).willReturn(null);

        mvc.perform(get("/me/avatar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void image_should_reject_anonymous_401_g0201() throws Exception {
        mvc.perform(get("/me/avatar"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("G0201"));
    }

    // ==================== DELETE /me/avatar ====================

    @Test
    void reset_should_delegate_and_return_mevo() throws Exception {
        loginAs(7L);
        given(avatarService.reset(7L)).willReturn(meVO(null));

        mvc.perform(delete("/me/avatar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.avatar").doesNotExist());
    }

    @Test
    void reset_should_reject_anonymous_401_g0201() throws Exception {
        mvc.perform(delete("/me/avatar").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("G0201"));
    }
}
