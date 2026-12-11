package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "用户登录请求")
public class LoginRequest {

    @Schema(description = "登录账号", example = "chenyuhang")
    @NotBlank(message = "请输入登录账号")
    private String username;

    @Schema(description = "登录密码", example = "Pulse123456")
    @NotBlank(message = "请输入登录密码")
    private String password;
}
