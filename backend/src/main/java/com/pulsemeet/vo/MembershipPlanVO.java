package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@Schema(description = "会员套餐定义")
public class MembershipPlanVO {

    private String code;
    private String name;
    private int days;
    private BigDecimal amount;
    private String description;
    private boolean recommended;
    private List<String> features;
}
