package com.interviewlab.ai.mapper;

import com.interviewlab.ai.entity.AiQuotaDaily;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** AiQuotaDaily Mapper（03 §1：SQL 在 Mapper，MyBatis-Plus BaseMapper；@Mapper 逐个标注，见 MybatisPlusConfig 类注释）。 */
@Mapper
public interface AiQuotaDailyMapper extends BaseMapper<AiQuotaDaily> {
}
