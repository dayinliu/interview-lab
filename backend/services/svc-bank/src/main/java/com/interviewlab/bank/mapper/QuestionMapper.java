package com.interviewlab.bank.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import com.interviewlab.bank.entity.Question;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 题目表 Mapper：BaseMapper 之外提供全文检索（ft_search ngram）与随机抽样自定义 SQL。
 * 全部仅返回上架题（status=1）供用户面（B4/B6/B7）使用；管理面走 Wrapper。
 */
@Mapper
public interface QuestionMapper extends BaseMapper<Question> {

    /**
     * B7 全文搜索（title+stem+quick_answer，ngram 分词，相关度倒序）。
     * q 已在服务层判空（G0101）；过滤条件可选拼接（position/category）。
     */
    @Select("""
            <script>
            SELECT q.*, MATCH(q.title, q.stem, q.quick_answer) AGAINST(#{q} IN NATURAL LANGUAGE MODE) AS relevance
            FROM question q
            WHERE q.status = 1
              AND MATCH(q.title, q.stem, q.quick_answer) AGAINST(#{q} IN NATURAL LANGUAGE MODE)
              <if test="positionId != null"> AND q.position_id = #{positionId}</if>
            ORDER BY relevance DESC, q.id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Question> searchByFulltext(@Param("q") String q,
                                    @Param("positionId") Long positionId,
                                    @Param("limit") int limit,
                                    @Param("offset") long offset);

    /** B7 搜索总数（与 searchByFulltext 同条件，仅计数）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM question q
            WHERE q.status = 1
              AND MATCH(q.title, q.stem, q.quick_answer) AGAINST(#{q} IN NATURAL LANGUAGE MODE)
              <if test="positionId != null"> AND q.position_id = #{positionId}</if>
            </script>
            """)
    long countByFulltext(@Param("q") String q, @Param("positionId") Long positionId);

    /** B6 随机抽题（上架题内 ORDER BY RAND 抽样，count 已在服务层限界 1~50）。 */
    @Select("""
            <script>
            SELECT * FROM question
            WHERE status = 1
              <if test="positionId != null"> AND position_id = #{positionId}</if>
              <if test="categoryId != null"> AND category_id = #{categoryId}</if>
              <if test="difficulty != null"> AND difficulty = #{difficulty}</if>
            ORDER BY RAND()
            LIMIT #{count}
            </script>
            """)
    List<Question> sampleRandom(@Param("positionId") Long positionId,
                                @Param("categoryId") Long categoryId,
                                @Param("difficulty") Integer difficulty,
                                @Param("count") int count);

    /** 按分类统计上架题数（B2/B3 计数位，group by 一次取全）。 */
    @Select("SELECT category_id AS cid, COUNT(*) AS cnt FROM question WHERE status = 1 "
            + "GROUP BY category_id")
    List<Map<String, Object>> countLiveByCategory();

    /** 按岗位统计上架题数（B1 计数位）。 */
    @Select("SELECT position_id AS pid, COUNT(*) AS cnt FROM question WHERE status = 1 "
            + "GROUP BY position_id")
    List<Map<String, Object>> countLiveByPosition();

    /** 按知识点统计上架题数（B3 计数位）。 */
    @Select("SELECT knowledge_id AS kid, COUNT(*) AS cnt FROM question WHERE status = 1 "
            + "AND knowledge_id IS NOT NULL GROUP BY knowledge_id")
    List<Map<String, Object>> countLiveByKnowledge();
}
