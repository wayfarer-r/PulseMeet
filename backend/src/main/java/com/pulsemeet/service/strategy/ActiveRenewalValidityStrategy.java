package com.pulsemeet.service.strategy;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 策略 B：会员未过期续费场景
 * 规则：member_start_time 保持不变，member_end_time = 原 member_end_time + addDays
 */
@Component
public class ActiveRenewalValidityStrategy implements MembershipValidityStrategy {

    @Override
    public boolean supports(LocalDateTime currentEndTime, LocalDateTime now) {
        return currentEndTime != null && currentEndTime.isAfter(now);
    }

    @Override
    public ValidityPeriod calculate(LocalDateTime currentStartTime, LocalDateTime currentEndTime, LocalDateTime now, int addDays) {
        LocalDateTime effectiveStart = currentStartTime != null ? currentStartTime : now;
        return new ValidityPeriod(effectiveStart, currentEndTime.plusDays(addDays));
    }
}
