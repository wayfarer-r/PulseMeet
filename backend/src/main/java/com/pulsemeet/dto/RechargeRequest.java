package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "会员模拟充值请求")
public class RechargeRequest {

    @Schema(description = "套餐编码：MONTH / QUARTER / YEAR", example = "QUARTER")
    @NotBlank(message = "请选择会员套餐")
    private String planCode;
}
