package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "主持人开启在线会议房间请求")
public class OpenMeetingRoomRequest {

    @Schema(description = "可选入会密码（留空则免密直接加入）")
    @Size(max = 32, message = "入会密码长度不能超过 32 位")
    private String password;

    @Schema(description = "是否允许参会者自由开启麦克风", example = "true")
    private Boolean allowParticipantMic = true;

    @Schema(description = "是否允许参会者开启摄像头", example = "true")
    private Boolean allowParticipantCamera = true;
}
