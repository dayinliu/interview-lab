package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.interviewlab.user.config.UserServiceProperties;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 默认管理员启动引导器（策略：每次启动确保存在并同步密码、角色与状态）。
 *
 * <ul>
 *   <li>当 {@code v2.user.bootstrap-admin.password}（即环境变量 {@code BOOTSTRAP_ADMIN_PASSWORD}
 *       或兼容变量 {@code ADMIN_PASSWORD}）为空或纯空白时直接跳过，不影响未配置环境与离线切片测试；</li>
 *   <li>非空时校验用户名与密码强度（遵循 {@link AccountPolicy}）：账号不存在则创建
 *       {@code role=ADMIN, status=1}；账号已存在则仅在密码不匹配或角色/状态非正常管理员时同步更新；</li>
 *   <li>脱敏红线（03 §5）：日志仅记录用户名与动作类型，严禁输出明文密码或 BCrypt 密文。</li>
 * </ul>
 */
@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private static final String ROLE_ADMIN = "ADMIN";
    private static final int STATUS_ACTIVE = 1;

    private final UserServiceProperties properties;
    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final AccountPolicy accountPolicy;

    public AdminBootstrapRunner(
            UserServiceProperties properties,
            SysUserMapper sysUserMapper,
            PasswordEncoder passwordEncoder,
            AccountPolicy accountPolicy) {
        this.properties = properties;
        this.sysUserMapper = sysUserMapper;
        this.passwordEncoder = passwordEncoder;
        this.accountPolicy = accountPolicy;
    }

    @Override
    public void run(ApplicationArguments args) {
        UserServiceProperties.BootstrapAdmin cfg = properties.getBootstrapAdmin();
        String rawPassword = cfg.getPassword();
        if (rawPassword == null || rawPassword.isBlank()) {
            return;
        }

        String username = cfg.getUsername() == null ? "" : cfg.getUsername().trim();
        accountPolicy.checkUsername(username);
        accountPolicy.checkPassword(rawPassword);

        SysUser existing = findByUsername(username);
        if (existing == null) {
            try {
                SysUser admin = new SysUser();
                admin.setUsername(username);
                admin.setPassword(passwordEncoder.encode(rawPassword));
                String nickname = cfg.getNickname();
                admin.setNickname((nickname == null || nickname.isBlank()) ? "系统管理员" : nickname.trim());
                admin.setRole(ROLE_ADMIN);
                admin.setStatus(STATUS_ACTIVE);
                sysUserMapper.insert(admin);
                log.info("Bootstrap admin created: username={}", username);
                return;
            } catch (DuplicateKeyException race) {
                existing = findByUsername(username);
                if (existing == null) {
                    throw race;
                }
            }
        }

        syncExisting(existing, username, rawPassword);
    }

    private SysUser findByUsername(String username) {
        return sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
    }

    private void syncExisting(SysUser existing, String username, String rawPassword) {
        boolean passwordMatched = existing.getPassword() != null
                && passwordEncoder.matches(rawPassword, existing.getPassword());
        boolean roleMatched = ROLE_ADMIN.equals(existing.getRole());
        boolean statusMatched = Integer.valueOf(STATUS_ACTIVE).equals(existing.getStatus());

        if (passwordMatched && roleMatched && statusMatched) {
            log.info("Bootstrap admin already synced: username={}", username);
            return;
        }

        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, existing.getId())
                .set(SysUser::getRole, ROLE_ADMIN)
                .set(SysUser::getStatus, STATUS_ACTIVE);
        if (!passwordMatched) {
            update.set(SysUser::getPassword, passwordEncoder.encode(rawPassword));
        }
        sysUserMapper.update(null, update);
        log.info("Bootstrap admin synced: username={}, passwordUpdated={}, roleUpdated={}, statusUpdated={}",
                username, !passwordMatched, !roleMatched, !statusMatched);
    }
}
