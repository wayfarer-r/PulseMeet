package com.pulsemeet.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pulsemeet.entity.MeetingMinutes;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface MeetingMinutesMapper extends BaseMapper<MeetingMinutes> {

    /**
     * 基于 MySQL 8.0 ngram 全文索引 + LIKE 兜底的会议纪要检索
     * 解决 ngram_token_size=2 导致单字查询漏召回的问题，同时支持日期范围与转录状态筛选。
     */
    @Select("""
            <script>
            SELECT *
            FROM meeting_minutes
            WHERE user_id = #{userId}
            <if test="keyword != null and keyword != ''">
              AND (
                MATCH(title, content) AGAINST(#{keyword} IN BOOLEAN MODE)
                OR title LIKE CONCAT('%', #{keyword}, '%')
                OR content LIKE CONCAT('%', #{keyword}, '%')
                OR summary_md LIKE CONCAT('%', #{keyword}, '%')
              )
            </if>
            <if test="startTime != null">
              AND create_time &gt;= #{startTime}
            </if>
            <if test="endTime != null">
              AND create_time &lt;= #{endTime}
            </if>
            <if test="status != null">
              AND transcribe_status = #{status}
            </if>
            ORDER BY
            <if test="keyword != null and keyword != ''">
              MATCH(title, content) AGAINST(#{keyword} IN BOOLEAN MODE) DESC,
            </if>
              create_time DESC, id DESC
            LIMIT 100
            </script>
            """)
    List<MeetingMinutes> searchUserMinutes(
            @Param("userId") Long userId,
            @Param("keyword") String keyword,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("status") Integer status
    );
}
