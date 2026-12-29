package com.interviewlab.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 用户头像（v2 个人中心头像接口增量，docs/v2/头像接口增量.md）：
 * {@code user_avatar} 独立表，user_id 主键，每账号最多一张。
 *
 * <p>jpeg 为服务端规范化（重编码去元数据）后的 320×320 JPEG ≤512KiB；
 * {@code version} 随每次覆盖自增（{@code UserAvatarMapper#upsertOverIncrement}），
 * {@code sys_user.avatar} 以 {@code /api/user/me/avatar?v=版本} 标记引用——
 * 客户端凭版本变更刷新，GET 响应 {@code Cache-Control: no-store} 不做 HTTP 缓存。</p>
 */
@TableName("user_avatar")
public class UserAvatar {

    /** 主人（= sys_user.id；读写在服务端经 UserContext 锁定本人，见 02 §4）。 */
    @TableId(type = IdType.INPUT)
    private Long userId;

    /** 最终 320×320 JPEG 二进制（MEDIUMBLOB）。 */
    private byte[] jpeg;

    /** 版本标记（每次覆盖 +1，缓存刷新依据）。 */
    private Integer version;

    private LocalDateTime updatedAt;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public byte[] getJpeg() {
        return jpeg;
    }

    public void setJpeg(byte[] jpeg) {
        this.jpeg = jpeg;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
