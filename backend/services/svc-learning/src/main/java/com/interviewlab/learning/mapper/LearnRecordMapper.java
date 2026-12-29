package com.interviewlab.learning.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.interviewlab.learning.entity.LearnRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;

/**
 * learn_record Mapper（MyBatis-Plus 3.5.7 BaseMapper）。
 * 逐接口标注 @Mapper（与 svc-bank 同款：离线切片上下文免 @MapperScan 阻断）。
 */
@Mapper
public interface LearnRecordMapper extends BaseMapper<LearnRecord> {
    // 唯一键冲突直接获得写锁，避免并发首读捕获重复键后再升级为排他锁。
    @Insert("""
            INSERT INTO learn_record
                (user_id, question_id, q_title, q_difficulty, position_code, read_count, last_read_at)
            VALUES (#{userId}, #{questionId}, #{qTitle}, #{qDifficulty}, #{positionCode}, 1, NOW())
            ON DUPLICATE KEY UPDATE read_count = read_count + 1, last_read_at = NOW()
            """)
    int incrementRead(LearnRecord record);
}
