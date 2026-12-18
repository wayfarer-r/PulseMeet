package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
@Schema(description = "参会者入会前公开会议信息")
public class PublicMeetingRoomInfoVO {

    private String meetingCode;
    private String title;
    private String hostName;

    /**
     * ACTIVE | ENDED | EXPIRED
     */
    private String status;
    private boolean requiresPassword;
    private boolean allowParticipantMic;
    private boolean allowParticipantCamera;
    private LocalDateTime startedAt;
    private LocalDateTime expiresAt;
}
