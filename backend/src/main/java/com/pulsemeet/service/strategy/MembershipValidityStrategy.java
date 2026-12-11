package com.pulsemeet.service.strategy;

import java.time.LocalDateTime;

/**
 * 会员有效期计算策略接口（策略模式）
 */
public interface MembershipValidityStrategy {

    /**
     * 判断当前策略是否适用于该用户当前会员状态
     */
    boolean supports(LocalDateTime currentEndTime, LocalDateTime now);

    /**
     * 计算充值后的新有效期起止时间
     */
    ValidityPeriod calculate(LocalDateTime currentStartTime, LocalDateTime currentEndTime, LocalDateTime now, int addDays);

    record ValidityPeriod(LocalDateTime startTime, LocalDateTime endTime) {
    }
}
