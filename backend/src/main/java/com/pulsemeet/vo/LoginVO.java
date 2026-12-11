package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "登录成功响应")
public class LoginVO {

    @Schema(description = "Sa-Token 登录凭证")
    private String token;

    @Schema(description = "当前用户资料与会员状态")
    private UserProfileVO user;
}
