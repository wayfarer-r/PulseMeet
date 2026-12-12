package com.pulsemeet.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

/**
 * 会议音视频转码落盘完成事件（观察者模式）
 * 用于解耦“会议录制落盘”与“阶段 4 异步 Whisper 纪要生成流水线”
 */
@Getter
public class MeetingMediaReadyEvent extends ApplicationEvent {

    private final Long meetingId;
    private final Long userId;
    private final String title;
    private final String videoPath;
    private final String audioPath;

    public MeetingMediaReadyEvent(
            Object source,
            Long meetingId,
            Long userId,
            String title,
            String videoPath,
            String audioPath
    ) {
        super(source);
        this.meetingId = meetingId;
        this.userId = userId;
        this.title = title;
        this.videoPath = videoPath;
        this.audioPath = audioPath;
    }
}
