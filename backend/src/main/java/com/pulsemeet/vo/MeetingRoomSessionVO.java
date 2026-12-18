package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
@Schema(description = "在线会议房间会话凭证")
public class MeetingRoomSessionVO {

    private Long meetingId;
    private String title;
    private String hostName;
    private String meetingCode;
    private String inviteUrl;
    private String localInviteUrl;
    private String serverUrl;
    private String roomName;
    private String token;
    private String identity;
    private String displayName;

    /**
     * HOST 或 PARTICIPANT
     */
    private String role;
    private boolean requiresPassword;
    private boolean allowParticipantMic;
    private boolean allowParticipantCamera;
    private LocalDateTime expiresAt;
}
