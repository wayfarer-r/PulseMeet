package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
@Schema(description = "会议记录视图对象")
public class MeetingVO {

    private Long id;
    private String title;
    private Integer plannedDurationSec;
    private Integer actualDurationSec;
    private String videoPath;
    private String audioPath;
    private boolean hasVideo;
    private boolean hasAudio;
    private Long videoFileSize;

    /**
     * 0-进行中 1-转码处理中 2-已完成 3-异常
     */
    private Integer meetingStatus;
    private String meetingStatusLabel;

    /**
     * 关联纪要转录状态：0-待转录 1-转录中 2-已完成 3-失败（null 表示尚未生成纪要记录）
     */
    private Integer transcribeStatus;
    private String transcribeStatusLabel;

    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private LocalDateTime createTime;
}
