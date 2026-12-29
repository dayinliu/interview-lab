package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.config.UserServiceProperties;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.support.LambdaTableInfoSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link AdminBootstrapRunner} 单元测试（使用纯测试占位口令，不含任何真实环境凭据）。
 */
@ExtendWith(MockitoExtension.class)
class AdminBootstrapRunnerTest {

    @Mock
    private SysUserMapper sysUserMapper;

    private UserServiceProperties properties;
    private PasswordEncoder passwordEncoder;
    private AccountPolicy accountPolicy;
    private AdminBootstrapRunner runner;

    @BeforeAll
    static void initLambdaColumnCache() {
        LambdaTableInfoSupport.initUserEntities();
    }

    @BeforeEach
    void setUp() {
        properties = new UserServiceProperties();
        passwordEncoder = new BCryptPasswordEncoder(4);
        accountPolicy = new AccountPolicy();
        runner = new AdminBootstrapRunner(properties, sysUserMapper, passwordEncoder, accountPolicy);
    }

    @Test
    void skipsWhenPasswordIsBlank() {
        properties.getBootstrapAdmin().setPassword("   ");

        runner.run(new DefaultApplicationArguments());

        verifyNoInteractions(sysUserMapper);
    }

    @Test
    void failsFastWhenPasswordDoesNotMeetPolicy() {
        properties.getBootstrapAdmin().setUsername("admin");
        properties.getBootstrapAdmin().setPassword("weak");

        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.U1102);

        verifyNoInteractions(sysUserMapper);
    }

    @Test
    void createsAdminWhenUserDoesNotExist() {
        properties.getBootstrapAdmin().setUsername("admin");
        properties.getBootstrapAdmin().setPassword("BootPass123!");
        properties.getBootstrapAdmin().setNickname("超级管理员");
        when(sysUserMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        runner.run(new DefaultApplicationArguments());

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper).insert(captor.capture());
        SysUser created = captor.getValue();
        assertThat(created.getUsername()).isEqualTo("admin");
        assertThat(created.getNickname()).isEqualTo("超级管理员");
        assertThat(created.getRole()).isEqualTo("ADMIN");
        assertThat(created.getStatus()).isEqualTo(1);
        assertThat(passwordEncoder.matches("BootPass123!", created.getPassword())).isTrue();
    }

    @Test
    void noOpWhenExistingAdminAlreadySynced() {
        properties.getBootstrapAdmin().setUsername("admin");
        properties.getBootstrapAdmin().setPassword("BootPass123!");

        SysUser existing = new SysUser();
        existing.setId(1L);
        existing.setUsername("admin");
        existing.setPassword(passwordEncoder.encode("BootPass123!"));
        existing.setRole("ADMIN");
        existing.setStatus(1);
        when(sysUserMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existing);

        runner.run(new DefaultApplicationArguments());

        verify(sysUserMapper, never()).insert(any(SysUser.class));
        verify(sysUserMapper, never()).update(isNull(), any(LambdaUpdateWrapper.class));
    }

    @Test
    void syncsPasswordRoleAndStatusWhenExistingDiffers() {
        properties.getBootstrapAdmin().setUsername("admin");
        properties.getBootstrapAdmin().setPassword("NewBoot456!");

        SysUser existing = new SysUser();
        existing.setId(7L);
        existing.setUsername("admin");
        existing.setPassword(passwordEncoder.encode("OldPass123!"));
        existing.setRole("USER");
        existing.setStatus(0);
        when(sysUserMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existing);

        runner.run(new DefaultApplicationArguments());

        verify(sysUserMapper, never()).insert(any(SysUser.class));
        verify(sysUserMapper).update(isNull(), any(LambdaUpdateWrapper.class));
    }

    @Test
    void fallsBackToSyncWhenConcurrentInsertHitsDuplicateKey() {
        properties.getBootstrapAdmin().setUsername("admin");
        properties.getBootstrapAdmin().setPassword("BootPass123!");

        SysUser raced = new SysUser();
        raced.setId(9L);
        raced.setUsername("admin");
        raced.setPassword(passwordEncoder.encode("OtherPass999!"));
        raced.setRole("USER");
        raced.setStatus(1);

        when(sysUserMapper.selectOne(any(LambdaQueryWrapper.class)))
                .thenReturn(null)
                .thenReturn(raced);
        when(sysUserMapper.insert(any(SysUser.class)))
                .thenThrow(new DuplicateKeyException("uk_username"));

        runner.run(new DefaultApplicationArguments());

        verify(sysUserMapper).update(isNull(), any(LambdaUpdateWrapper.class));
    }
}
