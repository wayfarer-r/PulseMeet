package com.pulsemeet.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 会员充值记录表实体 (member_recharge_log)
 */
@Data
@TableName("member_recharge_log")
public class MemberRechargeLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String planCode;

    private String planName;

    private Integer addDays;

    private BigDecimal amount;

    private LocalDateTime beforeEndTime;

    private LocalDateTime afterEndTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
