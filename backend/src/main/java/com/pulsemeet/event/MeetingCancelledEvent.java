package com.pulsemeet.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

/**
 * 会议被取消时触发，通知关联的在线会议房间同步关闭
 */
@Getter
public class MeetingCancelledEvent extends ApplicationEvent {

    private final Long meetingId;

    public MeetingCancelledEvent(Object source, Long meetingId) {
        super(source);
        this.meetingId = meetingId;
    }
}
