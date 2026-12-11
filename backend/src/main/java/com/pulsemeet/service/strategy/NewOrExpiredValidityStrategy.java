package com.pulsemeet.service.strategy;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 策略 A：首次开通或会员已过期场景
 * 规则：member_start_time = now，member_end_time = now + addDays
 */
@Component
public class NewOrExpiredValidityStrategy implements MembershipValidityStrategy {

    @Override
    public boolean supports(LocalDateTime currentEndTime, LocalDateTime now) {
        return currentEndTime == null || !currentEndTime.isAfter(now);
    }

    @Override
    public ValidityPeriod calculate(LocalDateTime currentStartTime, LocalDateTime currentEndTime, LocalDateTime now, int addDays) {
        return new ValidityPeriod(now, now.plusDays(addDays));
    }
}
