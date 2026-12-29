package com.interviewlab.bank.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import com.interviewlab.bank.entity.QuestionCollection;

/**
 * MyBatis-Plus 3.5.7 BaseMapper（04 §3.2 v2_bank 表映射；SQL 经 Wrapper 构造，
 * 复杂全文检索/分组统计 SQL 见 QuestionMapper 自定义方法）。
 */
@Mapper
public interface QuestionCollectionMapper extends BaseMapper<QuestionCollection> {
}
