package com.interviewlab.learning.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.interviewlab.learning.entity.RouteProgress;
import org.apache.ibatis.annotations.Mapper;

/**
 * route_progress Mapper（MyBatis-Plus 3.5.7 BaseMapper，SQL 全部经 Wrapper 构造，禁止 XML 散写）。
 * 逐接口标注 @Mapper（与 svc-bank 同款：离线切片上下文免 @MapperScan 阻断）。
 */
@Mapper
public interface RouteProgressMapper extends BaseMapper<RouteProgress> {
}
