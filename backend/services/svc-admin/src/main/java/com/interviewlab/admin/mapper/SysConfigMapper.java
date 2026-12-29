package com.interviewlab.admin.mapper;

import com.interviewlab.admin.entity.SysConfig;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** SysConfig Mapper（03 §1：SQL 在 Mapper，MyBatis-Plus BaseMapper；@Mapper 逐个标注，见 MybatisPlusConfig 类注释）。 */
@Mapper
public interface SysConfigMapper extends BaseMapper<SysConfig> {
}
