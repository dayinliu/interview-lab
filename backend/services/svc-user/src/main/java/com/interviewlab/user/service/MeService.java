package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.dto.ChangePasswordReq;
import com.interviewlab.user.dto.MeVO;
import com.interviewlab.user.dto.UpdateMeReq;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 当前用户资料（05 §5.4.1 A5~A7）：身份取网关透传的 UserContext（02 §4），
 * 服务端不做 JWT 解析；A5/A6 特有错误码为空，用户不存在复用 U3101，
 * 禁用账号拦 U2102（rev-arch R1 F-ARCH-05b：Token 有效但账号已被禁用时拒绝服务）。
 *
 * <p>写路径一律「目标列更新」（LambdaUpdateWrapper 只 SET 本次变更列），不再整行回写：
 * 资料与密码写入不得覆盖并发头像更新（v2 头像接口增量的并发一致性防线），
 * 头像/登录时间等无关列的并发写与本事务互不覆盖。</p>
 */
@Service
public class MeService {

    private static final Logger log = LoggerFactory.getLogger(MeService.class);

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final AccountPolicy accountPolicy;

    public MeService(SysUserMapper sysUserMapper, PasswordEncoder passwordEncoder, AccountPolicy accountPolicy) {
        this.sysUserMapper = sysUserMapper;
        this.passwordEncoder = passwordEncoder;
        this.accountPolicy = accountPolicy;
    }

    /** A5 当前用户信息。 */
    public MeVO me(long userId) {
        return toMeVO(requireValidUser(userId));
    }

    /** A6 更新资料（nickname/avatar 均可选），返回更新后全量。 */
    public MeVO updateMe(long userId, UpdateMeReq req) {
        requireValidUser(userId);
        LambdaUpdateWrapper<SysUser> set = new LambdaUpdateWrapper<SysUser>().eq(SysUser::getId, userId);
        if (req.nickname() != null) {
            set.set(SysUser::getNickname, req.nickname().trim());
        }
        if (req.avatar() != null) {
            set.set(SysUser::getAvatar, req.avatar().trim());
        }
        if (set.getSqlSet() == null || set.getSqlSet().isEmpty()) {
            // 两字段均未提供：无变更不落写（与原整行同值回写的外部可见结果一致）
            return me(userId);
        }
        sysUserMapper.update(null, set);
        return me(userId);
    }

    /** A7 修改密码：旧密码 U2101 → 新密码策略（格式/强度统一 U1102，qual R1）→ 落库（BCrypt 原样兼容）。 */
    public void changePassword(long userId, ChangePasswordReq req) {
        SysUser user = requireValidUser(userId);
        if (req.oldPassword() == null || !passwordEncoder.matches(req.oldPassword(), user.getPassword())) {
            throw new BizException(ErrorCode.U2101);
        }
        accountPolicy.checkPassword(req.newPassword());
        if (req.oldPassword().equals(req.newPassword())) {
            throw new BizException(ErrorCode.U1102, "新密码不能与当前密码相同");
        }
        // 目标列更新：仅 password 列，不整行回写（防覆盖并发头像更新）
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, userId)
                .set(SysUser::getPassword, passwordEncoder.encode(req.newPassword())));
        log.info("[Me] userId={} 修改密码成功", userId);
    }

    /** 加载并核验当前用户：不存在 U3101、禁用 U2102（A5~A7 与头像接口共用同一守卫）。 */
    SysUser requireValidUser(long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            // Token 有效但账号已删除（防枚举与用户管理共用 U3101）
            throw new BizException(ErrorCode.U3101);
        }
        if (!user.isEnabled()) {
            // Token 有效但账号已被禁用（F-ARCH-05b 守卫：me/改密/头像同样拒绝，与登录/刷新语义一致）
            throw new BizException(ErrorCode.U2102);
        }
        return user;
    }

    private static MeVO toMeVO(SysUser user) {
        return new MeVO(user.getId(), user.getUsername(), user.getNickname(), user.getRole(),
                user.getAvatar(), user.getCreatedAt(), user.getLastLoginAt());
    }
}
