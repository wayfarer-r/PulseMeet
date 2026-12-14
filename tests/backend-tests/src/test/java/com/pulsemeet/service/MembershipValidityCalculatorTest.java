package com.pulsemeet.service;

import com.pulsemeet.common.MembershipPlanEnum;
import com.pulsemeet.service.strategy.ActiveRenewalValidityStrategy;
import com.pulsemeet.service.strategy.MembershipValidityCalculator;
import com.pulsemeet.service.strategy.MembershipValidityStrategy;
import com.pulsemeet.service.strategy.NewOrExpiredValidityStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("会员有效期计算策略单元测试")
class MembershipValidityCalculatorTest {

    private MembershipValidityCalculator calculator;

    @BeforeEach
    void setUp() {
        calculator = new MembershipValidityCalculator(List.of(
                new NewOrExpiredValidityStrategy(),
                new ActiveRenewalValidityStrategy()
        ));
    }

    @Test
    @DisplayName("首次开通月度/季度/年度会员（30/90/120天）应从当前时间起算")
    void firstTimeActivationUsesNowAsStart() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 10, 0, 0);

        var monthPeriod = calculator.calculateNextPeriod(null, null, now, MembershipPlanEnum.MONTH.getDays());
        assertThat(monthPeriod.startTime()).isEqualTo(now);
        assertThat(monthPeriod.endTime()).isEqualTo(now.plusDays(30));

        var quarterPeriod = calculator.calculateNextPeriod(null, null, now, MembershipPlanEnum.QUARTER.getDays());
        assertThat(quarterPeriod.startTime()).isEqualTo(now);
        assertThat(quarterPeriod.endTime()).isEqualTo(now.plusDays(90));

        var yearPeriod = calculator.calculateNextPeriod(null, null, now, MembershipPlanEnum.YEAR.getDays());
        assertThat(yearPeriod.startTime()).isEqualTo(now);
        assertThat(yearPeriod.endTime()).isEqualTo(now.plusDays(120));
    }

    @Test
    @DisplayName("会员未过期续费时应保持原开始时间，并在原结束时间上顺延累加")
    void activeMemberRenewalKeepsStartAndExtendsEnd() {
        LocalDateTime originalStart = LocalDateTime.of(2026, 12, 1, 9, 30, 0);
        LocalDateTime originalEnd = LocalDateTime.of(2026, 12, 31, 9, 30, 0);
        LocalDateTime rechargeTime = LocalDateTime.of(2026, 12, 15, 14, 0, 0);

        MembershipValidityStrategy.ValidityPeriod renewed = calculator.calculateNextPeriod(
                originalStart, originalEnd, rechargeTime, MembershipPlanEnum.QUARTER.getDays()
        );

        assertThat(renewed.startTime()).isEqualTo(originalStart);
        assertThat(renewed.endTime()).isEqualTo(originalEnd.plusDays(90));
    }

    @Test
    @DisplayName("会员已过期后再次充值应重置开始时间为当前时间")
    void expiredMemberReactivationResetsStartTime() {
        LocalDateTime oldStart = LocalDateTime.of(2026, 10, 1, 8, 0, 0);
        LocalDateTime oldEnd = LocalDateTime.of(2026, 10, 31, 8, 0, 0);
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 18, 0, 0);

        var period = calculator.calculateNextPeriod(oldStart, oldEnd, now, MembershipPlanEnum.YEAR.getDays());

        assertThat(period.startTime()).isEqualTo(now);
        assertThat(period.endTime()).isEqualTo(now.plusDays(120));
    }

    @Test
    @DisplayName("边界测试：当前时间恰好等于原到期时间时视为已过期")
    void exactExpirationTimestampTreatedAsExpired() {
        LocalDateTime oldStart = LocalDateTime.of(2026, 11, 12, 12, 0, 0);
        LocalDateTime exactEnd = LocalDateTime.of(2026, 12, 12, 12, 0, 0);

        var period = calculator.calculateNextPeriod(oldStart, exactEnd, exactEnd, 30);

        assertThat(period.startTime()).isEqualTo(exactEnd);
        assertThat(period.endTime()).isEqualTo(exactEnd.plusDays(30));
        assertThat(calculator.isActiveMember(1, exactEnd, exactEnd)).isFalse();
        assertThat(calculator.calculateRemainingDays(exactEnd, exactEnd)).isZero();
    }

    @Test
    @DisplayName("剩余有效天数计算：未过期精确向上取整，过期返回 0")
    void remainingDaysCalculation() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 12, 0, 0);
        assertThat(calculator.calculateRemainingDays(now.plusHours(5), now)).isEqualTo(1L);
        assertThat(calculator.calculateRemainingDays(now.plusDays(30), now)).isEqualTo(30L);
        assertThat(calculator.calculateRemainingDays(now.minusSeconds(1), now)).isZero();
    }
}
