package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
@Schema(description = "会议纪要列表与检索结果项")
public class MinutesListItemVO {

    private Long id;
    private Long meetingId;
    private String title;

    /**
     * 命中的摘要/正文片段（纯文本，前端安全高亮）
     */
    private String snippet;

    private int matchCount;
    private Integer transcribeStatus;
    private String transcribeStatusLabel;
    private String errorMsg;
    private String filePath;
    private boolean hasVideo;
    private Integer actualDurationSec;
    private LocalDateTime meetingStartTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
