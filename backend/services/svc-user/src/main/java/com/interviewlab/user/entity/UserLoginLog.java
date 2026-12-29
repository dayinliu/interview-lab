package com.interviewlab.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 登录审计实体（04 §3.1 v2_user.user_login_log DDL 的 camelCase 映射）。
 *
 * <p>login_type：PASSWORD / WECHAT_MOCK；success：1 成功 0 失败；
 * user_id 对未知用户名的失败登录记录哨兵值 0（DDL user_id NOT NULL）。</p>
 */
@TableName("user_login_log")
public class UserLoginLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 逻辑引用 sys_user.id；未知用户失败登录记 0。 */
    private Long userId;

    /** PASSWORD / WECHAT_MOCK。 */
    private String loginType;

    /** 1 成功 0 失败。 */
    private Integer success;

    private String ip;

    private String userAgent;

    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getLoginType() {
        return loginType;
    }

    public void setLoginType(String loginType) {
        this.loginType = loginType;
    }

    public Integer getSuccess() {
        return success;
    }

    public void setSuccess(Integer success) {
        this.success = success;
    }

    public String getIp() {
        return ip;
    }

    public void setIp(String ip) {
        this.ip = ip;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
