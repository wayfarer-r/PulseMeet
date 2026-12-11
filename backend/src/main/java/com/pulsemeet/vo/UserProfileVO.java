package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
@Schema(description = "当前登录用户信息与会员状态")
public class UserProfileVO {

    private Long id;
    private String username;
    private String memberName;
    private String contact;

    @Schema(description = "用户类型：0-普通用户 1-会员用户")
    private Integer userType;

    @Schema(description = "用户类型展示文案")
    private String userTypeLabel;

    private LocalDateTime memberStartTime;
    private LocalDateTime memberEndTime;

    @Schema(description = "会员剩余有效天数（普通用户或已过期为 0）")
    private long remainingDays;

    @Schema(description = "当前允许的单次会议最大倒计时（秒）")
    private int maxMeetingDurationSec;

    private LocalDateTime createTime;
}
