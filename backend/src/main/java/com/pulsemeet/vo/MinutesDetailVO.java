package com.pulsemeet.vo;

import com.pulsemeet.engine.whisper.TranscriptSegment;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@Schema(description = "会议纪要完整详情视图")
public class MinutesDetailVO {

    private Long id;
    private Long meetingId;
    private String title;
    private String content;
    private List<TranscriptSegment> segments;
    private String summaryMd;
    private String filePath;

    /**
     * 0-待转录 1-转录中 2-已完成 3-失败
     */
    private Integer transcribeStatus;
    private String transcribeStatusLabel;
    private String errorMsg;

    private boolean hasVideo;
    private boolean hasAudio;
    private Integer actualDurationSec;
    private LocalDateTime meetingStartTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
