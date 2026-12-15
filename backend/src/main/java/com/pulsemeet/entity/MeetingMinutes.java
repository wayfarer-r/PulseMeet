package com.pulsemeet.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会议纪要表实体 (meeting_minutes)
 */
@Data
@TableName("meeting_minutes")
public class MeetingMinutes {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long meetingId;

    private Long userId;

    private String title;

    private String content;

    /**
     * 带时间戳分段 JSON 数组字符串
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String segmentsJson;

    private String summaryMd;

    private String filePath;

    /**
     * 0-待转录 1-转录中 2-已完成 3-失败
     */
    private Integer transcribeStatus;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String errorMsg;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
