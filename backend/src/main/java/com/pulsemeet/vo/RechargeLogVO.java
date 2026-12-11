package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@Schema(description = "会员充值流水记录")
public class RechargeLogVO {

    private Long id;
    private String orderNo;
    private String planCode;
    private String planName;
    private Integer addDays;
    private BigDecimal amount;
    private LocalDateTime beforeEndTime;
    private LocalDateTime afterEndTime;
    private LocalDateTime createTime;
}
