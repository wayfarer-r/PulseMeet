package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "SSE 实时转录进度推送事件")
public class TranscribeProgressVO {

    private Long meetingId;

    /**
     * 阶段编码：PENDING | PREPARING_AUDIO | TRANSCRIBING | SUMMARIZING | COMPLETED | FAILED
     */
    private String stage;

    private String stageLabel;

    /**
     * 进度百分比 0-100
     */
    private int percent;

    /**
     * 对应数据库 transcribe_status：0-待转录 1-转录中 2-已完成 3-失败
     */
    private int transcribeStatus;

    private String message;

    private LocalDateTime timestamp;
}
