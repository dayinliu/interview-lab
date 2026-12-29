package com.interviewlab.exam.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.interviewlab.exam.entity.ExamAttempt;
import org.apache.ibatis.annotations.Mapper;

/**
 * exam_attempt Mapper（MyBatis-Plus 3.5.7 BaseMapper，SQL 全部经 Wrapper 构造，禁止 XML 散写）。
 */
@Mapper
public interface ExamAttemptMapper extends BaseMapper<ExamAttempt> {
}
