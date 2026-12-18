package com.pulsemeet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 在线实时会议房间实体（与 meeting_record 一对一关联）
 */
@Data
@TableName("meeting_room")
public class MeetingRoom {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long meetingId;
    private Long hostUserId;
    private String roomName;
    private String meetingCode;
    private String passwordHash;
    private Integer allowParticipantMic;
    private Integer allowParticipantCamera;

    /**
     * 0-进行中 1-已结束 2-已超时关闭
     */
    private Integer roomStatus;

    private LocalDateTime startedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime endedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
