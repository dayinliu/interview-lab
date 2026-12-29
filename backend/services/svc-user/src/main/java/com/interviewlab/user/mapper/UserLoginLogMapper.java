package com.interviewlab.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.interviewlab.user.entity.UserLoginLog;

/**
 * 登录审计 Mapper（04 §3.1，idx_user_created 支撑安全页「最近登录」倒序）。
 */
public interface UserLoginLogMapper extends BaseMapper<UserLoginLog> {
}
