package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.user.dto.UserAdminVO;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.integration.OpsAuditReporter;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.support.LambdaTableInfoSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.verify;

/**
 * 管理端用户管理（A12~A15）：G0101 非法参数、U3101 用户不存在、审计异步上报。
 */
class UserAdminServiceTest {

    private SysUserMapper sysUserMapper;
    private PasswordEncoder passwordEncoder;
    private OpsAuditReporter auditReporter;
    private UserAdminService service;

    @BeforeAll
    static void initLambdaColumnCache() {
        LambdaTableInfoSupport.initUserEntities();
    }

    @BeforeEach
    void setUp() {
        sysUserMapper = Mockito.mock(SysUserMapper.class);
        passwordEncoder = Mockito.mock(PasswordEncoder.class);
        auditReporter = Mockito.mock(OpsAuditReporter.class);
        service = new UserAdminService(sysUserMapper, passwordEncoder, new AccountPolicy(), auditReporter);
    }

    @Test
    void should_page_users_desc_by_created_at() {
        SysUser row = row(1L, "admin", "ADMIN");
        given(sysUserMapper.selectPage(any(), any())).willAnswer(inv -> {
            Page<SysUser> page = inv.getArgument(0);
            page.setRecords(List.of(row));
            page.setTotal(1);
            return page;
        });

        PageVO<UserAdminVO> vo = service.page(new PageReq(1, 20), "ad", 1);

        assertThat(vo.getTotal()).isEqualTo(1);
        assertThat(vo.getList()).hasSize(1);
        assertThat(vo.getList().get(0).username()).isEqualTo("admin");
        assertThat(vo.getList().get(0).role()).isEqualTo("ADMIN");
        assertThat(vo.getPage()).isEqualTo(1);
        assertThat(vo.getSize()).isEqualTo(20);
    }

    @Test
    void should_update_status_and_report_audit() {
        given(sysUserMapper.selectById(5L)).willReturn(row(5L, "alice", "USER"));

        service.updateStatus(1L, "root", 5L, 0, "10.0.0.1");

        verifyTargetedUpdate();
        verify(auditReporter).reportAsync(eq(1L), eq("root"), eq("USER_DISABLE"), eq(5L), any(), eq("10.0.0.1"));
    }

    @Test
    void should_reject_status_invalid_value_g0101() {
        assertThatThrownBy(() -> service.updateStatus(1L, "root", 5L, 2, null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> service.updateStatus(1L, "root", 5L, null, null))
                .isInstanceOf(BizException.class);
    }

    @Test
    void should_update_role_and_report_audit() {
        given(sysUserMapper.selectById(5L)).willReturn(row(5L, "alice", "USER"));

        service.updateRole(1L, "root", 5L, "ADMIN", "10.0.0.1");

        verifyTargetedUpdate();
        verify(auditReporter).reportAsync(eq(1L), eq("root"), eq("USER_ROLE_CHANGE"), eq(5L), any(), eq("10.0.0.1"));
    }

    @Test
    void should_reject_role_invalid_value_g0101() {
        assertThatThrownBy(() -> service.updateRole(1L, "root", 5L, "SUPER", null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
    }

    @Test
    void should_reset_password_with_strength_and_audit() {
        SysUser row = row(5L, "alice", "USER");
        given(sysUserMapper.selectById(5L)).willReturn(row);
        given(passwordEncoder.encode("reset-pass1")).willReturn("$2a$10$new");

        service.resetPassword(1L, "root", 5L, "reset-pass1", "10.0.0.1");

        verify(passwordEncoder).encode("reset-pass1");
        assertThat(row.getPassword()).isEqualTo("$2a$10$new");
        verify(auditReporter).reportAsync(eq(1L), eq("root"), eq("USER_RESET_PASSWORD"), eq(5L), any(), eq("10.0.0.1"));
    }

    @Test
    void should_reject_reset_password_weak_u1102() {
        given(sysUserMapper.selectById(5L)).willReturn(row(5L, "alice", "USER"));
        assertThatThrownBy(() -> service.resetPassword(1L, "root", 5L, "1234567", null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        // 格式不符（含空白）→ 同码 U1102（qual R1：A15 无 U1101）
        assertThatThrownBy(() -> service.resetPassword(1L, "root", 5L, "a b1", null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
    }

    @Test
    void should_reject_missing_user_u3101() {
        given(sysUserMapper.selectById(anyLong())).willReturn(null);
        assertThatThrownBy(() -> service.updateStatus(1L, "root", 404L, 1, null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U3101));
        assertThatThrownBy(() -> service.updateRole(1L, "root", 404L, "USER", null))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.resetPassword(1L, "root", 404L, "reset-pass1", null))
                .isInstanceOf(BizException.class);
    }

    // ---- A13/A14 守卫（rev-qual 快改） ----

    @Test
    void should_reject_disabling_self_g0101() {
        given(sysUserMapper.selectById(1L)).willReturn(row(1L, "root", "ADMIN"));
        assertThatThrownBy(() -> service.updateStatus(1L, "root", 1L, 0, null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        verify(sysUserMapper, Mockito.never()).update(isNull(), any());
    }

    @Test
    void should_reject_demoting_last_admin_g0101() {
        SysUser lastAdmin = row(5L, "boss", "ADMIN");
        given(sysUserMapper.selectById(5L)).willReturn(lastAdmin);
        // 全库仅 1 名 ADMIN → 降级 G0101
        given(sysUserMapper.selectCount(any())).willReturn(1L);
        assertThatThrownBy(() -> service.updateRole(1L, "root", 5L, "USER", null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        verify(sysUserMapper, Mockito.never()).update(isNull(), any());

        // 还有其他 ADMIN → 允许降级
        given(sysUserMapper.selectCount(any())).willReturn(2L);
        service.updateRole(1L, "root", 5L, "USER", null);
        verifyTargetedUpdate();
    }

    // ---- LIKE 通配符转义（rev-qual 快改） ----

    @Test
    void escape_like_should_escape_wildcards_and_backslash() {
        assertThat(UserAdminService.escapeLike("a%b")).isEqualTo("a\\%b");
        assertThat(UserAdminService.escapeLike("a_b")).isEqualTo("a\\_b");
        assertThat(UserAdminService.escapeLike("a\\b")).isEqualTo("a\\\\b");
        assertThat(UserAdminService.escapeLike("plain")).isEqualTo("plain");
    }

    /** 捕获目标列更新 Wrapper，断言只 SET 目标列不整行回写（防覆盖并发头像）。 */
    private void verifyTargetedUpdate() {
        org.mockito.ArgumentCaptor<Wrapper<SysUser>> captor =
                org.mockito.ArgumentCaptor.forClass((Class) Wrapper.class);
        verify(sysUserMapper).update(isNull(), captor.capture());
        assertThat(((LambdaUpdateWrapper<SysUser>) captor.getValue()).getSqlSet()).isNotBlank();
    }

    private SysUser row(long id, String username, String role) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(username);
        user.setRole(role);
        user.setStatus(1);
        user.setCreatedAt(LocalDateTime.now());
        return user;
    }
}
