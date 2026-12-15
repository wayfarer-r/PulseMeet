package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "用户注册请求")
public class RegisterRequest {

    @Schema(description = "登录账号（3-32位字母、数字或下划线）", example = "chenyuhang")
    @NotBlank(message = "登录账号不能为空")
    @Pattern(regexp = "^[a-zA-Z0-9_]{3,32}$", message = "账号须为 3-32 位字母、数字或下划线")
    private String username;

    @Schema(description = "登录密码（6-32位）", example = "Pulse123456")
    @NotBlank(message = "登录密码不能为空")
    @Size(min = 6, max = 32, message = "密码长度须在 6-32 位之间")
    private String password;

    @Schema(description = "会员名称 / 昵称", example = "陈宇航")
    @NotBlank(message = "会员名称不能为空")
    @Size(min = 2, max = 32, message = "会员名称长度须在 2-32 位之间")
    private String memberName;

    @Schema(description = "联系方式（11位大陆手机号或有效邮箱）", example = "13800138000")
    @NotBlank(message = "联系方式不能为空")
    @Pattern(
            regexp = "^(1[3-9]\\d{9}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})$",
            message = "联系方式须为有效的 11 位手机号或邮箱地址"
    )
    private String contact;

    public void setUsername(String username) {
        this.username = username != null ? username.trim() : null;
    }

    public void setMemberName(String memberName) {
        this.memberName = memberName != null ? memberName.trim() : null;
    }

    public void setContact(String contact) {
        this.contact = contact != null ? contact.trim() : null;
    }
}
