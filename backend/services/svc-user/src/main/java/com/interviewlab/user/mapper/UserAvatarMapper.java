package com.interviewlab.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.interviewlab.user.entity.UserAvatar;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

/**
 * 用户头像 Mapper（v2 头像接口增量：user_avatar，user_id 主键每账号最多一张）。
 *
 * <p>覆盖上传用 MySQL {@code INSERT ... ON DUPLICATE KEY UPDATE} 单语句完成
 * 「首传插入 version=1 / 覆盖 jpeg 且 version+1」：冲突更新对已存在行加排他锁，
 * 并发覆盖同一账号时后到事务在行锁上排队，版本单调递增不丢失；UPDATE/SELECT 均经
 * BaseMapper Wrapper（03 §1 SQL 在 Mapper，注解 SQL 非 XML 散写）。</p>
 */
public interface UserAvatarMapper extends BaseMapper<UserAvatar> {

    /**
     * 首传插入 version=1；已存在则覆盖 jpeg 且 version 自增（updated_at 由列定义
     * DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP 维护）。
     * 返回受影响行数：1=插入，2=更新（MySQL ODKU 语义）。
     */
    @Insert("INSERT INTO user_avatar (user_id, jpeg, version) VALUES (#{userId}, #{jpeg}, 1) "
            + "ON DUPLICATE KEY UPDATE jpeg = VALUES(jpeg), version = version + 1")
    int upsertOverIncrement(@Param("userId") long userId, @Param("jpeg") byte[] jpeg);
}
