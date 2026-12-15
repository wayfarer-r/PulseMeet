package com.pulsemeet.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.service.MembershipService;
import com.pulsemeet.service.strategy.MembershipValidityCalculator;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("M4 会议用户会员功能模块专项测试（M4-TC-01 ~ M4-TC-07）")
class M4MembershipModuleTest extends BaseIntegrationTestSupport {

    @Autowired
    private MembershipService membershipService;
    @Autowired
    private MembershipValidityCalculator validityCalculator;

    @Test
    @DisplayName("M4-TC-01: 三档会员套餐列表（30天 / 90天 / 120天）接口查询与参数核验")
    void m4Tc01_listThreeMembershipPlans() throws Exception {
        String resp = mockMvc.perform(get("/api/membership/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(3))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode plans = parseResultJson(resp).path("data");
        assertThat(plans.get(0).path("code").asText()).isEqualTo("MONTH");
        assertThat(plans.get(0).path("days").asInt()).isEqualTo(30);
        assertThat(plans.get(0).path("amount").decimalValue()).isEqualByComparingTo("29.00");

        assertThat(plans.get(1).path("code").asText()).isEqualTo("QUARTER");
        assertThat(plans.get(1).path("days").asInt()).isEqualTo(90);
        assertThat(plans.get(1).path("amount").decimalValue()).isEqualByComparingTo("79.00");
        assertThat(plans.get(1).path("recommended").asBoolean()).isTrue();

        assertThat(plans.get(2).path("code").asText()).isEqualTo("YEAR");
        assertThat(plans.get(2).path("days").asInt()).isEqualTo(120);
        assertThat(plans.get(2).path("amount").decimalValue()).isEqualByComparingTo("199.00");
    }

    @Test
    @DisplayName("M4-TC-02: 未确认模拟支付前用户状态与充值流水无副作用基线核验")
    void m4Tc02_noSideEffectsBeforeConfirmingMockPayment() throws Exception {
        LoginVO login = registerAndLoginTestUser("m4_tc02");

        mockMvc.perform(get("/api/membership/plans").header("token", login.getToken()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/auth/me").header("token", login.getToken()))
                .andExpect(jsonPath("$.data.userType").value(0))
                .andExpect(jsonPath("$.data.remainingDays").value(0));

        mockMvc.perform(get("/api/membership/logs").header("token", login.getToken()))
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("M4-TC-03: 普通用户首次模拟充值开通（全覆盖 30天 / 90天 / 120天 三档套餐）")
    void m4Tc03_firstTimeRechargeForAllThreeTiers() throws Exception {
        Object[][] tiers = {
                {"MONTH", 30, "29.00"},
                {"QUARTER", 90, "79.00"},
                {"YEAR", 120, "199.00"}
        };

        for (Object[] tier : tiers) {
            String code = (String) tier[0];
            int expectedDays = (Integer) tier[1];
            LoginVO login = registerAndLoginTestUser("m4_tc03_" + code.toLowerCase());

            String resp = mockMvc.perform(post("/api/membership/recharge")
                            .header("token", login.getToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("planCode", code))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.user.userType").value(1))
                    .andExpect(jsonPath("$.data.user.remainingDays").value(expectedDays))
                    .andExpect(jsonPath("$.data.user.maxMeetingDurationSec").value(3600))
                    .andExpect(jsonPath("$.data.log.planCode").value(code))
                    .andExpect(jsonPath("$.data.log.addDays").value(expectedDays))
                    .andExpect(jsonPath("$.data.log.beforeEndTime").isEmpty())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

            JsonNode logNode = parseResultJson(resp).path("data").path("log");
            assertThat(logNode.path("orderNo").asText()).startsWith("#PM-");

            SysUser dbUser = sysUserMapper.selectById(login.getUser().getId());
            assertThat(dbUser.getUserType()).isEqualTo(1);
            assertThat(Duration.between(dbUser.getMemberStartTime(), dbUser.getMemberEndTime()).toDays())
                    .isEqualTo(expectedDays);
        }
    }

    @Test
    @DisplayName("M4-TC-04: 有效期内会员续费顺延累加计算（原开始时间不变、截止时间叠加）")
    void m4Tc04_activeMemberRenewalPreservesStartAndExtendsEnd() throws Exception {
        LoginVO login = registerAndLoginTestUser("m4_tc04");
        Long uid = login.getUser().getId();

        LocalDateTime t1 = LocalDateTime.now().minusDays(5).withNano(0);
        membershipService.rechargeAt(uid, "MONTH", t1);

        SysUser afterFirst = sysUserMapper.selectById(uid);
        LocalDateTime originalStart = afterFirst.getMemberStartTime();
        LocalDateTime firstEnd = afterFirst.getMemberEndTime();

        // 有效期内通过 HTTP 接口续费年度会员（+120 天）
        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("planCode", "YEAR"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.log.addDays").value(120));

        SysUser afterSecond = sysUserMapper.selectById(uid);
        assertThat(afterSecond.getMemberStartTime()).isEqualTo(originalStart);
        assertThat(afterSecond.getMemberEndTime()).isEqualTo(firstEnd.plusDays(120));

        // 校验流水记录共 2 条且倒序排列
        String logsResp = mockMvc.perform(get("/api/membership/logs").header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode logs = parseResultJson(logsResp).path("data");
        assertThat(logs.get(0).path("planCode").asText()).isEqualTo("YEAR");
        assertThat(logs.get(1).path("planCode").asText()).isEqualTo("MONTH");
    }

    @Test
    @DisplayName("M4-TC-05: 已过期会员重新模拟充值重置开始时间为当前时间")
    void m4Tc05_expiredMemberRechargeResetsStartTime() throws Exception {
        LoginVO login = registerAndLoginTestUser("m4_tc05");
        Long uid = login.getUser().getId();

        LocalDateTime oldStart = LocalDateTime.now().minusDays(60).withNano(0);
        membershipService.rechargeAt(uid, "MONTH", oldStart); // 已在 30 天前过期

        LocalDateTime beforeReopen = LocalDateTime.now().minusSeconds(2);
        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("planCode", "QUARTER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.user.userType").value(1))
                .andExpect(jsonPath("$.data.user.remainingDays").value(90));

        SysUser reopened = sysUserMapper.selectById(uid);
        assertThat(reopened.getMemberStartTime()).isAfter(beforeReopen);
        assertThat(Duration.between(reopened.getMemberStartTime(), reopened.getMemberEndTime()).toDays()).isEqualTo(90);
    }

    @Test
    @DisplayName("M4-TC-06: 到期秒级边界（now == memberEndTime）、不足24小时取整与非法天数拦截")
    void m4Tc06_exactExpirationBoundaryAndInvalidDaysCheck() {
        LocalDateTime exactNow = LocalDateTime.of(2026, 12, 15, 12, 0, 0);
        assertThat(validityCalculator.isActiveMember(1, exactNow, exactNow)).isFalse();
        assertThat(validityCalculator.calculateRemainingDays(exactNow, exactNow)).isZero();
        assertThat(validityCalculator.calculateRemainingDays(exactNow.plusHours(5), exactNow)).isEqualTo(1L);
        assertThat(validityCalculator.calculateRemainingDays(exactNow.minusSeconds(1), exactNow)).isZero();

        assertThatThrownBy(() -> validityCalculator.calculateNextPeriod(null, null, exactNow, 0))
                .hasFieldOrPropertyWithValue("code", ErrorCode.PARAM_ERROR.getCode());
    }

    @Test
    @DisplayName("M4-TC-07: 非法套餐编码拦截、大小写兼容与多用户充值流水隔离")
    void m4Tc07_invalidPlanCodeCaseInsensitivityAndLogsIsolation() throws Exception {
        LoginVO userA = registerAndLoginTestUser("m4_userA");
        LoginVO userB = registerAndLoginTestUser("m4_userB");

        // 空套餐码 -> code=400
        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", userA.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("planCode", ""))))
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));

        // 非法套餐编码 -> code=1004
        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", userA.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("planCode", "LIFETIME"))))
                .andExpect(jsonPath("$.code").value(ErrorCode.PLAN_NOT_FOUND.getCode()));

        // 小写套餐编码 "quarter" -> 正常兼容充值 +90 天
        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", userA.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("planCode", "quarter"))))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.log.addDays").value(90));

        // 用户 B 查询流水必须为空，不泄露用户 A 的流水
        mockMvc.perform(get("/api/membership/logs").header("token", userB.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }
}
