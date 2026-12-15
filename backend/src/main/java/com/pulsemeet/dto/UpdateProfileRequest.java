package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "修改个人资料请求")
public class UpdateProfileRequest {

    @Schema(description = "会员名称 / 昵称")
    @NotBlank(message = "会员名称不能为空")
    @Size(min = 2, max = 32, message = "会员名称长度须在 2-32 位之间")
    private String memberName;

    @Schema(description = "联系方式（手机号或邮箱）")
    @NotBlank(message = "联系方式不能为空")
    @Pattern(
            regexp = "^(1[3-9]\\d{9}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})$",
            message = "联系方式须为有效的 11 位手机号或邮箱地址"
    )
    private String contact;

    public void setMemberName(String memberName) {
        this.memberName = memberName != null ? memberName.trim() : null;
    }

    public void setContact(String contact) {
        this.contact = contact != null ? contact.trim() : null;
    }
}
