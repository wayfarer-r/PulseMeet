package com.pulsemeet.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会议记录表实体 (meeting_record)
 */
@Data
@TableName("meeting_record")
public class MeetingRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String title;

    private Integer plannedDurationSec;

    private Integer actualDurationSec;

    private String videoPath;

    private String audioPath;

    /**
     * 0-进行中 1-转码处理中 2-已完成 3-异常
     */
    private Integer meetingStatus;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
