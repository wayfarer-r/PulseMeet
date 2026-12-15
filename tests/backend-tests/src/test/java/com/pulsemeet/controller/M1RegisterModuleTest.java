package com.pulsemeet.controller;

import cn.hutool.crypto.digest.BCrypt;
import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("M1 会议注册模块专项测试（M1-TC-01 ~ M1-TC-08）")
class M1RegisterModuleTest extends BaseIntegrationTestSupport {

    @Test
    @DisplayName("M1-TC-01: 手机号联系方式正常注册与 sys_user 数据库全字段核验")
    void m1Tc01_normalPhoneRegistrationPersistsAllFields() throws Exception {
        String uname = uniqueUsername("m1_tc01");
        String body = objectMapper.writeValueAsString(Map.of(
                "username", uname,
                "password", "Pulse123",
                "memberName", "张测试",
                "contact", "13800138001"
        ));

        String resp = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.username").value(uname))
                .andExpect(jsonPath("$.data.memberName").value("张测试"))
                .andExpect(jsonPath("$.data.contact").value("13800138001"))
                .andExpect(jsonPath("$.data.userType").value(0))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        JsonNode root = parseResultJson(resp);
        long userId = root.path("data").path("id").asLong();
        trackUserForCleanup(userId);

        SysUser dbUser = sysUserMapper.selectById(userId);
        assertThat(dbUser).isNotNull();
        assertThat(dbUser.getMemberName()).isEqualTo("张测试");
        assertThat(dbUser.getContact()).isEqualTo("13800138001");
        assertThat(dbUser.getUserType()).isEqualTo(0);
        assertThat(dbUser.getMemberStartTime()).isNull();
        assertThat(dbUser.getMemberEndTime()).isNull();
        assertThat(dbUser.getCreateTime()).isNotNull();
        assertThat(dbUser.getUpdateTime()).isNotNull();
        assertThat(dbUser.getPasswordHash()).isNotEqualTo("Pulse123");
        assertThat(dbUser.getPasswordHash()).startsWith("$2a$");
        assertThat(BCrypt.checkpw("Pulse123", dbUser.getPasswordHash())).isTrue();
    }

    @Test
    @DisplayName("M1-TC-02: 邮箱格式联系方式正常注册入库")
    void m1Tc02_emailContactRegistrationSucceeds() throws Exception {
        String uname = uniqueUsername("m1_tc02");
        String body = objectMapper.writeValueAsString(Map.of(
                "username", uname,
                "password", "Pulse123",
                "memberName", "李邮箱",
                "contact", "qa.team@pulsemeet.cn"
        ));

        String resp = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.contact").value("qa.team@pulsemeet.cn"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        long userId = parseResultJson(resp).path("data").path("id").asLong();
        trackUserForCleanup(userId);
        assertThat(sysUserMapper.selectById(userId).getContact()).isEqualTo("qa.team@pulsemeet.cn");
    }

    @Test
    @DisplayName("M1-TC-03: 登录账号 username 长度边界（2/3/32/33位）与非法字符集拦截")
    void m1Tc03_usernameBoundaryAndCharsetValidation() throws Exception {
        // 下界外 2 位、上界外 33 位、非法字符
        String[] invalidUsernames = {"ab", "a".repeat(33), "user@01", "测试账号", "a b c"};
        for (String bad : invalidUsernames) {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", bad,
                                    "password", "Pulse123",
                                    "memberName", "测试名",
                                    "contact", "13800138000"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));
        }

        // 下界内 3 位与上界内 32 位
        String minValid = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 2);
        String maxValid = ("u_" + UUID.randomUUID().toString().replace("-", "")).substring(0, 32);
        for (String okName : new String[]{minValid, maxValid}) {
            String resp = mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", okName,
                                    "password", "Pulse123",
                                    "memberName", "边界用户",
                                    "contact", "13800138000"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            trackUserForCleanup(parseResultJson(resp).path("data").path("id").asLong());
        }
    }

    @Test
    @DisplayName("M1-TC-04: 登录密码长度边界（5位/6位/32位/33位）校验")
    void m1Tc04_passwordLengthBoundaryValidation() throws Exception {
        // 5 位（<6）与 33 位（>32）被拦截
        for (String badPwd : new String[]{"12345", "p".repeat(33), ""}) {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", uniqueUsername("pwd_bad"),
                                    "password", badPwd,
                                    "memberName", "密码校验",
                                    "contact", "13800138000"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));
        }

        // 6 位与 32 位合法通过
        for (String okPwd : new String[]{"123456", "P".repeat(32)}) {
            String resp = mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", uniqueUsername("pwd_ok"),
                                    "password", okPwd,
                                    "memberName", "密码边界",
                                    "contact", "13800138000"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            trackUserForCleanup(parseResultJson(resp).path("data").path("id").asLong());
        }
    }

    @Test
    @DisplayName("M1-TC-05: 会员名称边界与非法联系方式/空字段拦截校验")
    void m1Tc05_memberNameAndContactValidation() throws Exception {
        // 非法会员名称：1 个字、33 个字、纯空格
        for (String badName : new String[]{"张", "名".repeat(33), "   "}) {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", uniqueUsername("mn_bad"),
                                    "password", "Pulse123",
                                    "memberName", badName,
                                    "contact", "13800138000"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));
        }

        // 非法联系方式
        for (String badContact : new String[]{"12345678901", "1380013800", "bad-email@", "@test.com", ""}) {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", uniqueUsername("ct_bad"),
                                    "password", "Pulse123",
                                    "memberName", "合法昵称",
                                    "contact", badContact
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));
        }
    }

    @ParameterizedTest(name = "M1-TC-05 必填项 {0} 为 null")
    @CsvSource({"username,登录账号不能为空", "memberName,会员名称不能为空",
            "contact,联系方式不能为空", "password,登录密码不能为空"})
    void m1Tc05_rejectNullField(String field, String message) throws Exception {
        var request = objectMapper.createObjectNode()
                .put("username", uniqueUsername("null_field"))
                .put("password", "Pulse123")
                .put("memberName", "字段校验")
                .put("contact", "13800138000");
        request.putNull(field);
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value(containsString(message)));
    }

    @ParameterizedTest(name = "M1-TC-06 重复账号输入 [{0}]")
    @org.junit.jupiter.params.provider.ValueSource(strings = {"%s", " %s "})
    void m1Tc06_duplicateUsernameBlocked(String format) throws Exception {
        var existing = registerTestUser("dup_check", "Pulse123", "原用户", "13800138000");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", format.formatted(existing.getUsername()),
                                "password", "Other123",
                                "memberName", "重复者",
                                "contact", "13900139000"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.USERNAME_EXISTS.getCode()));
    }

    @Test
    @DisplayName("M1-TC-07: 注册接口防客户端伪造 userType 与会员有效期参数提权测试")
    void m1Tc07_preventsPrivilegeEscalationInRegisterPayload() throws Exception {
        String uname = uniqueUsername("anti_priv");
        String maliciousJson = """
                {
                  "username": "%s",
                  "password": "Pulse123",
                  "memberName": "试图提权者",
                  "contact": "13800138009",
                  "userType": 1,
                  "memberStartTime": "2026-01-01 00:00:00",
                  "memberEndTime": "2099-12-31 23:59:59"
                }
                """.formatted(uname);

        String resp = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(maliciousJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.userType").value(0))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        long userId = parseResultJson(resp).path("data").path("id").asLong();
        trackUserForCleanup(userId);

        SysUser dbUser = sysUserMapper.selectById(userId);
        assertThat(dbUser.getUserType()).isEqualTo(0);
        assertThat(dbUser.getMemberStartTime()).isNull();
        assertThat(dbUser.getMemberEndTime()).isNull();
    }

    @Test
    @DisplayName("M1-TC-08: 修改个人资料（会员名称与联系方式）正向更新与非法格式拦截")
    void m1Tc08_updateProfileValidAndInvalid() throws Exception {
        LoginVO login = registerAndLoginTestUser("m1_tc08");

        mockMvc.perform(put("/api/auth/profile")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "memberName", "张新名",
                                "contact", "13912345678"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.memberName").value("张新名"))
                .andExpect(jsonPath("$.data.contact").value("13912345678"));

        // 非法手机号拦截且不破坏已保存资料
        mockMvc.perform(put("/api/auth/profile")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "memberName", "张新名",
                                "contact", "111"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));

        SysUser dbUser = sysUserMapper.selectById(login.getUser().getId());
        assertThat(dbUser.getContact()).isEqualTo("13912345678");
    }
}
