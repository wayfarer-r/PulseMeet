package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "参会者加入在线会议请求")
public class JoinMeetingRoomRequest {

    @Schema(description = "参会者展示昵称", example = "李华")
    @NotBlank(message = "请输入参会昵称")
    @Size(min = 1, max = 24, message = "参会昵称长度须在 1-24 字之间")
    private String nickname;

    @Schema(description = "入会密码（房间未设密码时可空）")
    @Size(max = 32, message = "密码长度不能超过 32 位")
    private String password;
}
