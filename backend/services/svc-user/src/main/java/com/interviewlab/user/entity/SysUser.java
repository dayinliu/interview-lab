package com.interviewlab.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 用户实体（04 §3.1 v2_user.sys_user DDL 的 camelCase 映射）。
 *
 * <p>1.0 迁入账号（04 §6）：id/username/password(BCrypt 密文原样)/role/status/
 * wx_openid/created_at/updated_at/last_login_at 原值保留；avatar 为 2.0 新增列（迁移置 NULL）。</p>
 *
 * <p>status 语义（DDL COMMENT）：1 正常 0 禁用；role：USER/ADMIN。</p>
 */
@TableName("sys_user")
public class SysUser {

    /** 主键（1.0 迁入，值保持不变）。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录名（uk_username 唯一）。 */
    private String username;

    /** BCrypt 密文（03 §5 脱敏红线：禁止落日志）。 */
    private String password;

    /** 昵称。 */
    private String nickname;

    /** USER/ADMIN。 */
    private String role;

    /** 1 正常 0 禁用。 */
    private Integer status;

    /** 微信 openid（mock 扫码绑定；uk_wx_openid 唯一）。 */
    private String wxOpenid;

    /** 头像 URL（2.0 新增，本地默认空）。 */
    private String avatar;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime lastLoginAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getWxOpenid() {
        return wxOpenid;
    }

    public void setWxOpenid(String wxOpenid) {
        this.wxOpenid = wxOpenid;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public LocalDateTime getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(LocalDateTime lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }

    /** 是否启用（status=1）。 */
    public boolean isEnabled() {
        return status != null && status == 1;
    }

    /** 是否管理员（role=ADMIN）。 */
    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }
}
