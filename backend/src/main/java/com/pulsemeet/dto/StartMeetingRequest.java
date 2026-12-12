package com.pulsemeet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "发起会议请求")
public class StartMeetingRequest {

    @Schema(description = "会议标题", example = "Q4 产品设计与架构评审会")
    @NotBlank(message = "请输入会议标题")
    @Size(min = 2, max = 120, message = "会议标题长度须在 2-120 字之间")
    private String title;

    @Schema(description = "计划倒计时时长（秒）", example = "180")
    @NotNull(message = "请设置会议倒计时时长")
    @Min(value = 10, message = "单次会议时长至少为 10 秒")
    private Integer plannedDurationSec;
}
