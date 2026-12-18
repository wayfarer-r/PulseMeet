package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "主持人调整参会者发布权限请求（如允许举手人开麦）")
public class GrantParticipantPublishRequest {

    @Schema(description = "是否允许开麦", example = "true")
    private boolean allowMic = true;

    @Schema(description = "是否允许开摄像头", example = "true")
    private boolean allowCamera = true;
}
