package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "主持人远程控制参会者音轨静音请求")
public class MuteParticipantRequest {

    @Schema(description = "LiveKit 音轨 SID")
    @NotBlank(message = "缺少音轨标识 trackSid")
    private String trackSid;

    @Schema(description = "是否静音", example = "true")
    private boolean muted = true;
}
