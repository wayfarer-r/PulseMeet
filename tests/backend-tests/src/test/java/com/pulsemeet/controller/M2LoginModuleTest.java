package com.pulsemeet.controller;

import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.UserProfileVO;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("M2 登录模块与全局鉴权专项测试（M2-TC-01 ~ M2-TC-06 及健康探针）")
class M2LoginModuleTest extends BaseIntegrationTestSupport {

    @Test
    @DisplayName("Step1-Smoke: 系统健康探针 /api/health 四大指标核验")
    void smoke_systemHealthProbeReady() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.databaseConnected").value(true))
                .andExpect(jsonPath("$.data.ffmpegAvailable").value(true))
                .andExpect(jsonPath("$.data.storageReady").value(true));
    }

    @Test
    @DisplayName("M2-TC-01: 正确账号密码（含首尾空格兼容）登录签发 Token 与 HttpOnly Cookie")
    void m2Tc01_validLoginIssuesTokenAndHttpOnlyCookie() throws Exception {
        UserProfileVO created = registerTestUser("m2_tc01", "Pulse123", "登录测试员", "13800138002");

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "  " + created.getUsername() + "  ",
                                "password", "Pulse123"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.user.username").value(created.getUsername()))
                .andExpect(jsonPath("$.data.user.memberName").value("登录测试员"))
                .andReturn();

        java.util.List<String> setCookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).isNotEmpty();
        assertThat(setCookies).anySatisfy(cookie ->
                assertThat(cookie).contains("token=")
                        .contains("Path=/api")
                        .contains("HttpOnly")
                        .contains("SameSite=Strict")
        );
    }

    @Test
    @DisplayName("M2-TC-02: 不存在账号、错误密码与密码大小写敏感统一拦截（防账号枚举）")
    void m2Tc02_invalidCredentialsUnifiedRejection() throws Exception {
        UserProfileVO created = registerTestUser("m2_tc02", "Pulse123", "密码校验员", "13800138003");

        String[][] badCases = {
                {"non_existent_user_999", "Pulse123"},
                {created.getUsername(), "Wrong999"},
                {created.getUsername(), "pulse123"} // 大小写敏感
        };

        for (String[] pair : badCases) {
            MvcResult res = mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", pair[0],
                                    "password", pair[1]
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_CREDENTIALS.getCode()))
                    .andExpect(jsonPath("$.message").value("账号或密码错误"))
                    .andReturn();

            assertThat(res.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        }
    }

    @Test
    @DisplayName("M2-TC-03: 登录必填项空值校验")
    void m2Tc03_emptyCredentialsRejected() throws Exception {
        for (Map<String, String> payload : new Map[]{
                Map.of("username", "", "password", "Pulse123"),
                Map.of("username", "demo", "password", ""),
                Map.of("username", "   ", "password", "   ")
        }) {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(payload)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));
        }
    }

    @Test
    @DisplayName("M2-TC-04: 未登录或伪造 Token 访问受保护接口返回 401，白名单接口正常放行")
    void m2Tc04_unauthenticatedAndForgedTokenBlocked() throws Exception {
        String[] protectedGetUrls = {"/api/auth/me", "/api/meetings", "/api/minutes", "/api/minutes/search", "/api/membership/logs"};
        for (String url : protectedGetUrls) {
            mockMvc.perform(get(url))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.getCode()));

            mockMvc.perform(get(url).header("token", "forged-fake-uuid-token"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.getCode()));
        }

        // 白名单公开接口无需登录
        mockMvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/api/membership/plans")).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("M2-TC-05: Header Token 与 HttpOnly Cookie 双通道会话恢复 /api/auth/me 一致性")
    void m2Tc05_sessionRecoveryViaHeaderAndCookie() throws Exception {
        var login = registerAndLoginTestUser("m2_tc05");

        // 通过 Header token 获取
        mockMvc.perform(get("/api/auth/me").header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(login.getUser().getId()));

        // 仅通过 HttpOnly Cookie 获取
        mockMvc.perform(get("/api/auth/me").cookie(new Cookie("token", login.getToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(login.getUser().getId()));
    }

    @Test
    @DisplayName("M2-TC-06: 安全退出登录销毁服务端会话与清除 Cookie，旧 Token 立即失效")
    void m2Tc06_logoutDestroysServerTokenAndClearsCookie() throws Exception {
        UserProfileVO user = registerTestUser("m2_tc06", "Pulse123", "退出测试员", "13800138006");
        String loginResp = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", user.getUsername(),
                                "password", "Pulse123"
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String token = parseResultJson(loginResp).path("data").path("token").asText();

        MvcResult logoutRes = mockMvc.perform(post("/api/auth/logout").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();

        String clearCookie = logoutRes.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(clearCookie).contains("Max-Age=0");

        // 旧 Token 再次请求立即返回 401
        mockMvc.perform(get("/api/auth/me").header("token", token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.getCode()));
    }
}
