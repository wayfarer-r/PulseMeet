package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@Schema(description = "会员充值完成结果")
public class RechargeResultVO {

    @Schema(description = "本次充值生成的流水记录")
    private RechargeLogVO log;

    @Schema(description = "刷新后的最新用户资料与会员有效期")
    private UserProfileVO user;
}
