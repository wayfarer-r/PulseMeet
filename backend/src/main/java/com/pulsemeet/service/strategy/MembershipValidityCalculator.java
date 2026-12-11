package com.pulsemeet.service.strategy;

import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 会员有效期计算器（策略上下文）
 */
@Component
public class MembershipValidityCalculator {

    private final List<MembershipValidityStrategy> strategies;

    public MembershipValidityCalculator(List<MembershipValidityStrategy> strategies) {
        this.strategies = strategies;
    }

    public MembershipValidityStrategy.ValidityPeriod calculateNextPeriod(
            LocalDateTime currentStartTime,
            LocalDateTime currentEndTime,
            LocalDateTime now,
            int addDays
    ) {
        if (addDays <= 0) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "充值天数必须大于 0");
        }
        return strategies.stream()
                .filter(strategy -> strategy.supports(currentEndTime, now))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.SYSTEM_ERROR, "未找到匹配的会员有效期计算策略"))
                .calculate(currentStartTime, currentEndTime, now, addDays);
    }

    /**
     * 判断当前是否处于有效会员期内
     */
    public boolean isActiveMember(Integer userType, LocalDateTime memberEndTime, LocalDateTime now) {
        return userType != null && userType == 1 && memberEndTime != null && memberEndTime.isAfter(now);
    }

    /**
     * 计算剩余有效天数（未过期不足 24 小时按 1 天计；已过期或无有效期返回 0）
     */
    public long calculateRemainingDays(LocalDateTime memberEndTime, LocalDateTime now) {
        if (memberEndTime == null || !memberEndTime.isAfter(now)) {
            return 0L;
        }
        long seconds = Duration.between(now, memberEndTime).getSeconds();
        return (seconds + 86_399L) / 86_400L;
    }
}
