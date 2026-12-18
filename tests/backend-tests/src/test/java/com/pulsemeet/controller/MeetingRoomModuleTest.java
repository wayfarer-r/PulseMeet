package com.pulsemeet.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("在线会议房间、9位会议号免登录加入与权限隔离专项测试")
class MeetingRoomModuleTest extends BaseIntegrationTestSupport {

    @Test
    @DisplayName("主持人开启会议室生成9位会议号与Host JWT；他人免登录校验密码加入获Participant JWT；关闭后拒绝加入")
    void hostOpenParticipantJoinAndCloseLifecycle() throws Exception {
        LoginVO host = registerAndLoginTestUser("room_host");
        LoginVO other = registerAndLoginTestUser("room_other");

        // 1. 主持人先创建进行中的会议
        String startResp = mockMvc.perform(post("/api/meetings/start")
                        .header("token", host.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "腾讯会议风协同评审会",
                                "plannedDurationSec", 120
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        long meetingId = parseResultJson(startResp).path("data").path("id").asLong();

        // 2. 非会议发起人尝试开启在线会议室 -> 必须 403 越权拦截
        mockMvc.perform(post("/api/meetings/{id}/room/open", meetingId)
                        .header("token", other.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));

        // 3. 主持人开启带密码的在线房间（允许参会者开麦与开摄像头）
        String openResp = mockMvc.perform(post("/api/meetings/{id}/room/open", meetingId)
                        .header("token", host.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "password", "8866",
                                "allowParticipantMic", true,
                                "allowParticipantCamera", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.role").value("HOST"))
                .andExpect(jsonPath("$.data.requiresPassword").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode openData = parseResultJson(openResp).path("data");
        String meetingCode = openData.path("meetingCode").asText();
        String hostToken = openData.path("token").asText();
        assertThat(meetingCode).matches("\\d{9}");
        assertThat(openData.path("inviteUrl").asText()).endsWith("/join/" + meetingCode);

        JsonNode hostClaims = decodeJwtPayload(hostToken);
        assertThat(hostClaims.path("video").path("roomAdmin").asBoolean()).isTrue();
        assertThat(hostClaims.path("video").path("canPublish").asBoolean()).isTrue();

        // 4. 参会者不携带登录 token 查询公开信息（Sa-Token 放行）
        mockMvc.perform(get("/api/public/meeting-rooms/{code}", meetingCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("腾讯会议风协同评审会"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.requiresPassword").value(true));

        // 5. 密码错误时返回业务错误码 4004（不返回 401）
        mockMvc.perform(post("/api/public/meeting-rooms/{code}/join", meetingCode)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "李华",
                                "password", "wrong"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.MEETING_ROOM_PASSWORD_WRONG.getCode()));

        // 6. 正确密码免登录加入：服务端生成参会者 identity，JWT 允许开麦/开摄像头但严禁 roomAdmin 与抢屏幕
        String joinResp = mockMvc.perform(post("/api/public/meeting-rooms/{code}/join", meetingCode)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "李华",
                                "password", "8866"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.role").value("PARTICIPANT"))
                .andExpect(jsonPath("$.data.displayName").value("李华"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode joinData = parseResultJson(joinResp).path("data");
        assertThat(joinData.path("identity").asText()).startsWith("p-");
        JsonNode viewerClaims = decodeJwtPayload(joinData.path("token").asText());
        assertThat(viewerClaims.path("video").path("roomAdmin").asBoolean(false)).isFalse();
        assertThat(viewerClaims.path("video").path("canPublish").asBoolean()).isTrue();
        assertThat(viewerClaims.path("video").path("canPublishSources").toString())
                .contains("microphone")
                .contains("camera")
                .doesNotContain("screen_share");

        // 7. 主持人结束在线房间后，公开状态变为 ENDED 且拒绝新参会者进入
        mockMvc.perform(post("/api/meetings/{id}/room/close", meetingId)
                        .header("token", host.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/api/public/meeting-rooms/{code}", meetingCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ENDED"));

        mockMvc.perform(post("/api/public/meeting-rooms/{code}/join", meetingCode)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "迟到同学",
                                "password", "8866"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.MEETING_ROOM_ENDED.getCode()));

        MeetingRecord rec = meetingRecordMapper.selectById(meetingId);
        assertThat(rec).isNotNull();
    }

    private JsonNode decodeJwtPayload(String jwt) throws Exception {
        String[] parts = jwt.split("\\.");
        byte[] decoded = Base64.getUrlDecoder().decode(parts[1]);
        return objectMapper.readTree(new String(decoded, StandardCharsets.UTF_8));
    }
}
