package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.dto.ChangePasswordReq;
import com.interviewlab.user.dto.MeVO;
import com.interviewlab.user.dto.UpdateMeReq;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.support.LambdaTableInfoSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 资料与改密（A5~A7）：U3101 用户不存在、U2101 旧密码错误、U1102 新密码强度。
 * 写路径为「目标列更新」（LambdaUpdateWrapper 只 SET 变更列）——
 * 资料与密码写入不得覆盖并发头像更新（v2 头像接口增量的并发一致性防线）。
 */
class MeServiceTest {

    private SysUserMapper sysUserMapper;
    private PasswordEncoder passwordEncoder;
    private MeService meService;

    @BeforeAll
    static void initLambdaColumnCache() {
        LambdaTableInfoSupport.initUserEntities();
    }

    @BeforeEach
    void setUp() {
        sysUserMapper = Mockito.mock(SysUserMapper.class);
        passwordEncoder = Mockito.mock(PasswordEncoder.class);
        meService = new MeService(sysUserMapper, passwordEncoder, new AccountPolicy());
    }

    private SysUser user() {
        SysUser user = new SysUser();
        user.setId(7L);
        user.setUsername("alice");
        user.setNickname("Alice");
        user.setRole("USER");
        user.setStatus(1);
        user.setPassword("$2a$10$hash");
        user.setAvatar("https://a/1.png");
        user.setCreatedAt(LocalDateTime.of(2026, 1, 1, 9, 0));
        user.setLastLoginAt(LocalDateTime.of(2026, 12, 28, 8, 30));
        return user;
    }

    /** 捕获目标列更新 Wrapper，取 sqlSet 断言写入列范围。 */
    @SuppressWarnings("unchecked")
    private String capturedSqlSet() {
        ArgumentCaptor<Wrapper<SysUser>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(sysUserMapper).update(isNull(), captor.capture());
        return ((LambdaUpdateWrapper<SysUser>) captor.getValue()).getSqlSet();
    }

    @Test
    void should_return_me_fields() {
        given(sysUserMapper.selectById(7L)).willReturn(user());
        MeVO vo = meService.me(7L);
        assertThat(vo.id()).isEqualTo(7L);
        assertThat(vo.username()).isEqualTo("alice");
        assertThat(vo.avatar()).isEqualTo("https://a/1.png");
        assertThat(vo.createdAt()).isNotNull();
        assertThat(vo.lastLoginAt()).isNotNull();
    }

    @Test
    void should_throw_u3101_when_user_missing() {
        given(sysUserMapper.selectById(anyLong())).willReturn(null);
        assertThatThrownBy(() -> meService.me(999L))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U3101));
    }

    @Test
    void should_throw_u2102_when_account_disabled_f_arch_05b() {
        // Token 有效但账号已被禁用 → me/改密/资料更新一律 U2102（rev-arch R1 F-ARCH-05b 一行守卫）
        SysUser disabled = user();
        disabled.setStatus(0);
        given(sysUserMapper.selectById(7L)).willReturn(disabled);
        assertThatThrownBy(() -> meService.me(7L))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
        assertThatThrownBy(() -> meService.changePassword(7L, new ChangePasswordReq("old-pass", "new-pass1")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
        assertThatThrownBy(() -> meService.updateMe(7L, new UpdateMeReq("新昵称", null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
    }

    @Test
    void should_update_nickname_and_avatar() {
        SysUser pre = user();
        SysUser post = user();
        post.setNickname("新昵称");
        post.setAvatar("https://a/2.png");
        given(sysUserMapper.selectById(7L)).willReturn(pre, post);
        MeVO vo = meService.updateMe(7L, new UpdateMeReq(" 新昵称 ", "https://a/2.png"));
        assertThat(vo.nickname()).isEqualTo("新昵称");
        assertThat(vo.avatar()).isEqualTo("https://a/2.png");
        String sqlSet = capturedSqlSet();
        assertThat(sqlSet).contains("nickname").contains("avatar");
    }

    @Test
    void should_update_nickname_only_without_touching_avatar_column() {
        // 并发一致性防线：仅改昵称的资料写入不得覆盖并发头像更新（avatar 列不在 SET 范围）
        SysUser pre = user();
        SysUser post = user();
        post.setNickname("新昵称");
        given(sysUserMapper.selectById(7L)).willReturn(pre, post);
        MeVO vo = meService.updateMe(7L, new UpdateMeReq(" 新昵称 ", null));
        assertThat(vo.nickname()).isEqualTo("新昵称");
        String sqlSet = capturedSqlSet();
        assertThat(sqlSet).as("仅 nickname 入 SET").contains("nickname")
                .as("avatar 列不得被资料写入回写").doesNotContain("avatar");
    }

    @Test
    void should_return_current_profile_without_write_when_no_fields_given() {
        given(sysUserMapper.selectById(7L)).willReturn(user());
        MeVO vo = meService.updateMe(7L, new UpdateMeReq(null, null));
        assertThat(vo.username()).isEqualTo("alice");
        verify(sysUserMapper, never()).update(isNull(), any());
    }

    @Test
    void should_change_password_verify_old_then_strength() {
        SysUser user = user();
        given(sysUserMapper.selectById(7L)).willReturn(user);
        given(passwordEncoder.matches("old-pass", "$2a$10$hash")).willReturn(true);

        meService.changePassword(7L, new ChangePasswordReq("old-pass", "new-pass1"));

        String sqlSet = capturedSqlSet();
        assertThat(sqlSet).as("改密只写 password 列").contains("password")
                .as("改密不得覆盖并发头像更新").doesNotContain("avatar");
    }

    @Test
    void should_reject_unchanged_password_without_writing() {
        given(sysUserMapper.selectById(7L)).willReturn(user());
        given(passwordEncoder.matches("same-pass1", "$2a$10$hash")).willReturn(true);
        assertThatThrownBy(() -> meService.changePassword(7L, new ChangePasswordReq("same-pass1", "same-pass1")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        verify(passwordEncoder, never()).encode(any());
        verify(sysUserMapper, never()).update(isNull(), any());
    }

    @Test
    void should_reject_change_password_wrong_old_u2101() {
        given(sysUserMapper.selectById(7L)).willReturn(user());
        given(passwordEncoder.matches("bad", "$2a$10$hash")).willReturn(false);
        assertThatThrownBy(() -> meService.changePassword(7L, new ChangePasswordReq("bad", "new-pass1")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2101));
    }

    @Test
    void should_reject_change_password_weak_new_u1102() {
        given(sysUserMapper.selectById(7L)).willReturn(user());
        given(passwordEncoder.matches("old-pass", "$2a$10$hash")).willReturn(true);
        assertThatThrownBy(() -> meService.changePassword(7L, new ChangePasswordReq("old-pass", "1234567")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
        // 格式不符（过短/含空白）→ 同码 U1102（qual R1：A7 无 U1101）
        assertThatThrownBy(() -> meService.changePassword(7L, new ChangePasswordReq("old-pass", "a b1")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U1102));
    }
}
