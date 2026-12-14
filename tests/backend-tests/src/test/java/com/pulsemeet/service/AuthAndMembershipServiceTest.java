package com.pulsemeet.service;

import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.dto.RegisterRequest;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.mapper.SysUserMapper;
import com.pulsemeet.vo.RechargeResultVO;
import com.pulsemeet.vo.UserProfileVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
@DisplayName("账号注册、会员充值与过期降级集成测试（事务自动回滚）")
class AuthAndMembershipServiceTest {

    @Autowired
    private AuthService authService;
    @Autowired
    private MembershipService membershipService;
    @Autowired
    private SysUserMapper sysUserMapper;

    @Test
    @DisplayName("完整闭环：注册 -> 查重拦截 -> 首次开通30天 -> 续费120天 -> 过期自动降级")
    void fullAccountAndMembershipLifecycle() {
        RegisterRequest req = new RegisterRequest();
        req.setUsername("ut_pulse_user");
        req.setPassword("Secure123");
        req.setMemberName("单元测试用户");
        req.setContact("13812345678");

        // 1. 注册成功，默认普通用户，允许时长 180 秒
        UserProfileVO created = authService.register(req);
        assertThat(created.getId()).isNotNull();
        assertThat(created.getUserType()).isEqualTo(0);
        assertThat(created.getRemainingDays()).isZero();
        assertThat(created.getMaxMeetingDurationSec()).isEqualTo(180);

        // 2. 重复账号注册被拦截
        assertThatThrownBy(() -> authService.register(req))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.USERNAME_EXISTS.getCode());

        // 3. 首次开通月度会员（30天）
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 12, 10, 0, 0);
        RechargeResultVO firstRecharge = membershipService.rechargeAt(created.getId(), "MONTH", t1);
        assertThat(firstRecharge.getUser().getUserType()).isEqualTo(1);
        assertThat(firstRecharge.getUser().getMemberStartTime()).isEqualTo(t1);
        assertThat(firstRecharge.getUser().getMemberEndTime()).isEqualTo(t1.plusDays(30));
        assertThat(firstRecharge.getUser().getMaxMeetingDurationSec()).isEqualTo(3600);

        // 4. 有效期内续费年度会员（120天），开始时间不变，截止时间累计 +120天
        LocalDateTime t2 = t1.plusDays(10);
        RechargeResultVO secondRecharge = membershipService.rechargeAt(created.getId(), "YEAR", t2);
        assertThat(secondRecharge.getUser().getMemberStartTime()).isEqualTo(t1);
        assertThat(secondRecharge.getUser().getMemberEndTime()).isEqualTo(t1.plusDays(150));
        assertThat(membershipService.listUserRechargeLogs(created.getId())).hasSize(2);

        // 5. 模拟会员过期后查询用户信息，自动同步降级为普通用户
        SysUser dbUser = sysUserMapper.selectById(created.getId());
        dbUser.setMemberEndTime(LocalDateTime.now().minusMinutes(5));
        sysUserMapper.updateById(dbUser);

        UserProfileVO afterExpired = authService.getCurrentUserProfile(created.getId());
        assertThat(afterExpired.getUserType()).isEqualTo(0);
        assertThat(afterExpired.getRemainingDays()).isZero();
        assertThat(sysUserMapper.selectById(created.getId()).getUserType()).isEqualTo(0);
    }
}
