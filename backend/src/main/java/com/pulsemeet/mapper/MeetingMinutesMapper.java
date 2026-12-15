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
            SELECT mm.*
            FROM meeting_minutes mm
            LEFT JOIN meeting_record mr ON mm.meeting_id = mr.id
            WHERE mm.user_id = #{userId}
            <if test="likeKeyword != null and likeKeyword != ''">
              AND (
                <if test="booleanKeyword != null and booleanKeyword != ''">
                  MATCH(mm.title, mm.content) AGAINST(#{booleanKeyword} IN BOOLEAN MODE)
                  OR
                </if>
                mm.title LIKE CONCAT('%', #{likeKeyword}, '%') ESCAPE '!'
                OR mm.content LIKE CONCAT('%', #{likeKeyword}, '%') ESCAPE '!'
                OR mm.summary_md LIKE CONCAT('%', #{likeKeyword}, '%') ESCAPE '!'
              )
            </if>
            <if test="startTime != null">
              AND COALESCE(mr.start_time, mm.create_time) &gt;= #{startTime}
            </if>
            <if test="endTime != null">
              AND COALESCE(mr.start_time, mm.create_time) &lt;= #{endTime}
            </if>
            <if test="status != null">
              AND mm.transcribe_status = #{status}
            </if>
            ORDER BY
            <if test="booleanKeyword != null and booleanKeyword != ''">
              MATCH(mm.title, mm.content) AGAINST(#{booleanKeyword} IN BOOLEAN MODE) DESC,
            </if>
              COALESCE(mr.start_time, mm.create_time) DESC, mm.id DESC
            LIMIT 100
            </script>
            """)
    List<MeetingMinutes> searchUserMinutes(
            @Param("userId") Long userId,
            @Param("booleanKeyword") String booleanKeyword,
            @Param("likeKeyword") String likeKeyword,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            @Param("status") Integer status
    );
}
