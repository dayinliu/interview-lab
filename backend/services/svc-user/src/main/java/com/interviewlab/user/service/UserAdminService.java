package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理端用户管理（05 §5.4.1 A12~A15，ADMIN 网关 RoleCheck + 服务端二次校验）。
 * 管理写操作经 OpsAuditReporter 异步归口审计（02 §6，失败不重试）。
 */
@Service
public class UserAdminService {

    private static final Logger log = LoggerFactory.getLogger(UserAdminService.class);

    private static final Set<String> VALID_ROLES = Set.of("USER", "ADMIN");

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final AccountPolicy accountPolicy;
    private final OpsAuditReporter auditReporter;

    public UserAdminService(SysUserMapper sysUserMapper, PasswordEncoder passwordEncoder,
                            AccountPolicy accountPolicy, OpsAuditReporter auditReporter) {
        this.sysUserMapper = sysUserMapper;
        this.passwordEncoder = passwordEncoder;
        this.accountPolicy = accountPolicy;
        this.auditReporter = auditReporter;
    }

    /**
     * A12 分页列表：keyword 模糊匹配 username/nickname（LIKE 通配符转义防模式注入），
     * status 精确过滤，created_at 倒序。
     */
    public PageVO<UserAdminVO> page(PageReq pageReq, String keyword, Integer status) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = escapeLike(keyword.trim());
            wrapper.and(w -> w.like(SysUser::getUsername, kw).or().like(SysUser::getNickname, kw));
        }
        if (status != null) {
            wrapper.eq(SysUser::getStatus, status);
        }
        wrapper.orderByDesc(SysUser::getCreatedAt);
        Page<SysUser> page = sysUserMapper.selectPage(Page.of(pageReq.getPage(), pageReq.getSize()), wrapper);
        List<UserAdminVO> list = page.getRecords().stream().map(UserAdminService::toVO).toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /**
     * A13 启用/禁用（status 0/1，非法值 G0101；用户不存在 U3101；
     * 禁用自己 G0101——防管理员误操作自断管理入口）。
     */
    public void updateStatus(long actorId, String actorName, long id, Integer status, String ip) {
        if (status == null || (status != 0 && status != 1)) {
            throw new BizException(ErrorCode.G0101);
        }
        SysUser user = requireUser(id);
        if (status == 0 && user.getId() == actorId) {
            throw new BizException(ErrorCode.G0101, "不能禁用当前登录账号自身");
        }
        user.setStatus(status);
        // 目标列更新（仅 status）：不整行回写，防覆盖并发头像等列（并发一致性防线）
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, id)
                .set(SysUser::getStatus, status));
        log.info("[Admin] userId={} 修改用户 {} status={}", actorId, id, status);
        auditReporter.reportAsync(actorId, actorName, status == 0 ? "USER_DISABLE" : "USER_ENABLE", id,
                Map.of("status", status), ip);
    }

    /**
     * A14 角色调整（USER/ADMIN，非法值 G0101；用户不存在 U3101；
     * 降级最后一名 ADMIN G0101——系统必须始终保留至少一名管理员）。
     */
    public void updateRole(long actorId, String actorName, long id, String role, String ip) {
        if (role == null || !VALID_ROLES.contains(role)) {
            throw new BizException(ErrorCode.G0101);
        }
        SysUser user = requireUser(id);
        if ("USER".equals(role) && "ADMIN".equals(user.getRole())
                && sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getRole, "ADMIN")) <= 1) {
            throw new BizException(ErrorCode.G0101, "至少保留一名 ADMIN，禁止降级最后一名管理员");
        }
        user.setRole(role);
        // 目标列更新（仅 role）：不整行回写，防覆盖并发头像等列（并发一致性防线）
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, id)
                .set(SysUser::getRole, role));
        log.info("[Admin] userId={} 修改用户 {} role={}", actorId, id, role);
        auditReporter.reportAsync(actorId, actorName, "USER_ROLE_CHANGE", id,
                Map.of("role", role), ip);
    }

    /** A15 重置密码（策略 U1102——格式/强度统一，qual R1；用户不存在 U3101）。 */
    public void resetPassword(long actorId, String actorName, long id, String password, String ip) {
        SysUser user = requireUser(id);
        accountPolicy.checkPassword(password);
        user.setPassword(passwordEncoder.encode(password));
        // 目标列更新（仅 password）：不整行回写，防覆盖并发头像等列（并发一致性防线）
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, id)
                .set(SysUser::getPassword, user.getPassword()));
        log.info("[Admin] userId={} 重置用户 {} 密码", actorId, id);
        auditReporter.reportAsync(actorId, actorName, "USER_RESET_PASSWORD", id,
                Map.of("resetBy", actorId), ip);
    }

    private SysUser requireUser(long id) {
        SysUser user = sysUserMapper.selectById(id);
        if (user == null) {
            throw new BizException(ErrorCode.U3101);
        }
        return user;
    }

    /**
     * LIKE 关键词通配符转义（rev-qual 快改）：{@code %}、{@code _}、{@code \} 前加
     * 反斜杠，使 keyword 按字面匹配——MySQL 默认 LIKE 转义符即反斜杠
     * （compose 未开启 NO_BACKSLASH_ESCAPES，标准模式）。
     */
    static String escapeLike(String keyword) {
        StringBuilder sb = new StringBuilder(keyword.length());
        for (int i = 0; i < keyword.length(); i++) {
            char c = keyword.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static UserAdminVO toVO(SysUser user) {
        return new UserAdminVO(user.getId(), user.getUsername(), user.getNickname(), user.getRole(),
                user.getStatus(), user.getCreatedAt(), user.getLastLoginAt());
    }
}
