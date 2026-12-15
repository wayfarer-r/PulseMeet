package com.pulsemeet.integration;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.service.MeetingService;
import com.pulsemeet.service.MinutesPipelineService;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("跨模块交互联动集成测试套件（IT-01 ~ IT-19）")
class InterModuleIntegrationTest extends BaseIntegrationTestSupport {

    private String savedWhisperMode;
    private String savedWhisperBaseUrl;
    private String savedWhisperApiKey;
    private boolean savedLlmEnabled;

    @BeforeEach
    void backupProps() {
        savedWhisperMode = meetingProperties.getWhisper().getMode();
        savedWhisperBaseUrl = meetingProperties.getWhisper().getApi().getBaseUrl();
        savedWhisperApiKey = meetingProperties.getWhisper().getApi().getApiKey();
        savedLlmEnabled = meetingProperties.getLlm().isEnabled();
    }

    @AfterEach
    void restoreProps() {
        meetingProperties.getWhisper().setMode(savedWhisperMode);
        meetingProperties.getWhisper().getApi().setBaseUrl(savedWhisperBaseUrl);
        meetingProperties.getWhisper().getApi().setApiKey(savedWhisperApiKey);
        meetingProperties.getLlm().setEnabled(savedLlmEnabled);
    }

    @Test
    @DisplayName("IT-01 & IT-02 (M1↔M2): 注册即串联自动登录闭环及资料更新跨会话同步")
    void it01And02_registerAutoLoginAndProfileSyncAcrossSessions() throws Exception {
        String uname = uniqueUsername("it01_user");
        // M1 注册
        String regResp = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", uname,
                                "password", "Pass1234",
                                "memberName", "联调测试员",
                                "contact", "13811112222"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long uid = parseResultJson(regResp).path("data").path("id").asLong();
        trackUserForCleanup(uid);

        // M2 串联登录
        String loginResp = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", uname,
                                "password", "Pass1234"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.user.memberName").value("联调测试员"))
                .andExpect(jsonPath("$.data.user.userType").value(0))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String token1 = parseResultJson(loginResp).path("data").path("token").asText();

        // IT-02: 修改资料后退出并重新登录，验证会话档案全局一致
        mockMvc.perform(put("/api/auth/profile")
                        .header("token", token1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "memberName", "联调组长",
                                "contact", "leader@pulsemeet.cn"
                        ))))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/api/auth/logout").header("token", token1))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", uname,
                                "password", "Pass1234"
                        ))))
                .andExpect(jsonPath("$.data.user.memberName").value("联调组长"))
                .andExpect(jsonPath("$.data.user.contact").value("leader@pulsemeet.cn"));
    }

    @Test
    @DisplayName("IT-03 ~ IT-05 (M1/M2↔M4): 初始会员基线首次激活、到期重登/刷新自动降级回写及公开/保护接口鉴权边界")
    void it03To05_membershipActivationExpirationDowngradeAndAuthBoundary() throws Exception {
        // IT-05: 未登录公开套餐接口 200 vs 充值与流水接口 401
        mockMvc.perform(get("/api/membership/plans")).andExpect(status().isOk());
        mockMvc.perform(post("/api/membership/recharge")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planCode\":\"MONTH\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/membership/logs")).andExpect(status().isUnauthorized());

        // IT-03: 新注册普通用户初始基线 -> 首次模拟充值激活
        LoginVO login = registerAndLoginTestUser("it03_member");
        Long uid = login.getUser().getId();

        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planCode\":\"MONTH\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.log.beforeEndTime").isEmpty())
                .andExpect(jsonPath("$.data.user.userType").value(1));

        // IT-04: 模拟会员有效期届满 -> 调用 /api/auth/me 自动将数据库 user_type 降级回写为 0
        SysUser dbUser = sysUserMapper.selectById(uid);
        dbUser.setMemberEndTime(LocalDateTime.now().minusMinutes(5));
        sysUserMapper.updateById(dbUser);
        assertThat(sysUserMapper.selectById(uid).getUserType()).isEqualTo(1); // 降级前库中仍为 1

        mockMvc.perform(get("/api/auth/me").header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userType").value(0))
                .andExpect(jsonPath("$.data.remainingDays").value(0))
                .andExpect(jsonPath("$.data.maxMeetingDurationSec").value(180));

        assertThat(sysUserMapper.selectById(uid).getUserType()).isEqualTo(0);
    }

    @Test
    @DisplayName("IT-07 (M2↔M3): 登录 HttpOnly Cookie 支撑 HTML5 <video> 流媒体播放与退出后 401 拦截")
    void it07_httpOnlyCookieAuthenticatesMediaStreamAndLogoutRevokesAccess() throws Exception {
        LoginVO login = registerAndLoginTestUser("it07_cookie");
        long meetingId = createAndUploadShortMeeting(login.getToken(), "Cookie流媒体鉴权会议", 60, true);

        // 不带 token Header、仅携带 HttpOnly Cookie 请求 Range 视频流 -> HTTP 206
        mockMvc.perform(get("/api/meetings/{id}/video", meetingId)
                        .cookie(new Cookie("token", login.getToken()))
                        .header(HttpHeaders.RANGE, "bytes=0-255"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"));

        // 安全退出销毁服务端登录态后，再用原 Cookie 请求视频流 -> HTTP 401
        mockMvc.perform(post("/api/auth/logout").cookie(new Cookie("token", login.getToken())))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/meetings/{id}/video", meetingId)
                        .cookie(new Cookie("token", login.getToken())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("IT-08 普通用户 3 分钟拦截，充值后免重登解锁 60 分钟")
    void it08_membershipDurationQuotaUnlock() throws Exception {
        LoginVO login = registerAndLoginTestUser("it08_quota");

        // 1. 普通用户请求 600 秒（10分钟）-> 拦截返回 code=2002
        mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "超限长会议尝试",
                                "plannedDurationSec", 600
                        ))))
                .andExpect(jsonPath("$.code").value(ErrorCode.MEETING_DURATION_EXCEEDED.getCode()));

        // 2. 模拟支付开通季度会员（90天）后，不重新登录，直接发起 1800 秒（30分钟）会议 -> 成功
        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planCode\":\"QUARTER\"}"))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "会员30分钟架构评审",
                                "plannedDurationSec", 1800
                        ))))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.plannedDurationSec").value(1800));

    }

    @Test
    @DisplayName("IT-09 会话期间过期应拒绝长会并将用户降级落库")
    void it09_expiredMembershipRevokesQuotaAndPersistsDowngrade() throws Exception {
        LoginVO login = registerAndLoginTestUser("it09_expired");
        Long uid = login.getUser().getId();
        mockMvc.perform(post("/api/membership/recharge")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planCode\":\"QUARTER\"}"))
                .andExpect(jsonPath("$.data.user.maxMeetingDurationSec").value(3600));
        SysUser user = sysUserMapper.selectById(uid);
        user.setMemberStartTime(LocalDateTime.now().minusDays(90).minusMinutes(1));
        user.setMemberEndTime(LocalDateTime.now().minusMinutes(1));
        sysUserMapper.updateById(user);

        mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "过期后尝试15分钟长会议",
                                "plannedDurationSec", 900
                        ))))
                .andExpect(jsonPath("$.code").value(ErrorCode.MEETING_DURATION_EXCEEDED.getCode()));
        assertThat(sysUserMapper.selectById(uid).getUserType()).isEqualTo(0);
    }

    @Test
    @DisplayName("IT-10, IT-11, IT-13, IT-14, IT-15, IT-16 (M3↔M5↔M6): 事件驱动异步转录、静音闭环、即时索引、编辑三端反向同步、时间戳 Range 回溯与级联删除")
    void it10To16_mediaEventAsyncWhisperSearchEditSyncRangeSeekAndCascadeDelete() throws Exception {
        String whisperJson = """
                {
                  "language": "zh",
                  "text": "今天评审系统架构。李明需要明天提交测试报告。",
                  "segments": [
                    {"id": 0, "start": 0.0, "end": 1.0, "text": "今天评审系统架构。"},
                    {"id": 1, "start": 1.0, "end": 2.0, "text": "李明需要明天提交测试报告。"}
                  ]
                }
                """;
        String mockUrl = startMockOpenAiServer(200, whisperJson, 0, 200, "{}");
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-it10-key");
        meetingProperties.getLlm().setEnabled(false);

        LoginVO login = registerAndLoginTestUser("it10_pipeline");

        // IT-10: 上传录制流 -> FFmpeg 落盘 -> MeetingMediaReadyEvent 自动异步触发 Whisper 双重持久化
        long meetingId = createAndUploadShortMeeting(login.getToken(), "旧会议标题", 120, true);
        MeetingMinutes completed = awaitMinutesStatus(meetingId, MinutesPipelineService.STATUS_COMPLETED, 6000);
        assertThat(completed).isNotNull();
        assertThat(completed.getContent()).contains("测试报告");

        Path mp4File = storageConfig.resolveSafePath(meetingRecordMapper.selectById(meetingId).getVideoPath());
        Path wavFile = storageConfig.resolveSafePath(meetingRecordMapper.selectById(meetingId).getAudioPath());
        Path mdFile = storageConfig.resolveSafePath(completed.getFilePath());
        assertThat(Files.exists(mp4File)).isTrue();
        assertThat(Files.exists(wavFile)).isTrue();
        assertThat(Files.exists(mdFile)).isTrue();

        // IT-14: 新转录完成纪要即时纳入 ngram 多字词与 LIKE 单字检索
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "测试报告")
                        .param("status", "2"))
                .andExpect(jsonPath("$.data.totalMeetings").value(1));
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "架"))
                .andExpect(jsonPath("$.data.totalMeetings").value(1));

        // IT-16: 获取纪要详情时间戳分段并联动请求 HTTP 206 Range 视频流
        String detailResp = mockMvc.perform(get("/api/minutes/{meetingId}", meetingId)
                        .header("token", login.getToken()))
                .andExpect(jsonPath("$.data.segments.length()").value(2))
                .andExpect(jsonPath("$.data.hasVideo").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        double segStart = parseResultJson(detailResp).path("data").path("segments").get(1).path("startSec").asDouble();
        assertThat(segStart).isEqualTo(1.0);

        mockMvc.perform(get("/api/meetings/{id}/video", meetingId)
                        .cookie(new Cookie("token", login.getToken()))
                        .header(HttpHeaders.RANGE, "bytes=128-511"))
                .andExpect(status().isPartialContent());

        // IT-15: 在线编辑纪要标题与正文 -> 同步更新本地 .md、全文检索与 meeting_record 主表标题
        mockMvc.perform(put("/api/minutes/{meetingId}", meetingId)
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Q4 终版架构定稿会",
                                "summaryMd", "## 摘要\n定稿完成",
                                "content", "新增检索词里程碑Omega"
                        ))))
                .andExpect(jsonPath("$.code").value(200));

        assertThat(meetingRecordMapper.selectById(meetingId).getTitle()).isEqualTo("Q4 终版架构定稿会");
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "里程碑Omega"))
                .andExpect(jsonPath("$.data.totalMeetings").value(1));

        String editedArchive = Files.readString(mdFile);

        // IT-13: 删除会议记录 -> 数据库主从表级联清理 + .mp4 / .wav / .md 三类物理文件全部销毁
        mockMvc.perform(delete("/api/meetings/{id}", meetingId)
                        .header("token", login.getToken()))
                .andExpect(jsonPath("$.code").value(200));

        assertThat(meetingRecordMapper.selectById(meetingId)).isNull();
        assertThat(meetingMinutesMapper.selectOne(
                new LambdaQueryWrapper<MeetingMinutes>().eq(MeetingMinutes::getMeetingId, meetingId))).isNull();
        assertThat(Files.exists(mp4File)).isFalse();
        assertThat(Files.exists(wavFile)).isFalse();
        assertThat(Files.exists(mdFile)).isFalse();

        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "里程碑Omega"))
                .andExpect(jsonPath("$.data.totalMeetings").value(0));

        // IT-11: 无音轨纯画面录制 -> FFmpeg 静音 WAV 兜底 + Whisper 空返回 -> 规则静音摘要平滑闭环
        String silentWhisperJson = "{\"language\":\"zh\",\"text\":\"\",\"segments\":[]}";
        String silentMockUrl = startMockOpenAiServer(200, silentWhisperJson, 0, 200, "{}");
        meetingProperties.getWhisper().getApi().setBaseUrl(silentMockUrl);

        long silentMeetingId = createAndUploadShortMeeting(login.getToken(), "全程静音画面共享会议", 60, false);
        MeetingMinutes silentMin = awaitMinutesStatus(silentMeetingId, MinutesPipelineService.STATUS_COMPLETED, 6000);
        assertThat(silentMin).isNotNull();
        assertThat(silentMin.getSummaryMd()).contains("暂未识别到有效语音内容");
        if (silentMin.getFilePath() != null) {
            trackFileForCleanup(storageConfig.resolveSafePath(silentMin.getFilePath()));
        }
        // 留到最后校验，避免编辑失败时阻断前面的级联删除与静音场景。
        assertThat(editedArchive).as("IT-15 保存后的本地归档应同时更新标题和正文")
                .contains("# Q4 终版架构定稿会", "里程碑Omega");
    }

    @Test
    @DisplayName("IT-12 (M3↔M5): FFmpeg 转码失败与 Whisper 转录失败的双向故障隔离及一键重转恢复")
    void it12_bidirectionalFaultIsolationAndRetranscribeRecovery() throws Exception {
        LoginVO login = registerAndLoginTestUser("it12_fault");

        // 阶段 A: 上传损坏流导致 M3 FFmpeg 失败 -> 不应创建或启动 M5 转录纪要
        String startResp = mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("title", "FFmpeg失败隔离测试", "plannedDurationSec", 60))))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long corruptId = parseResultJson(startResp).path("data").path("id").asLong();

        MockMultipartFile corruptFile = new MockMultipartFile("file", "bad.webm", "video/webm", "CORRUPT".getBytes());
        mockMvc.perform(multipart("/api/meetings/{id}/upload", corruptId)
                        .file(corruptFile)
                        .header("token", login.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.MEDIA_PROCESS_ERROR.getCode()));

        assertThat(meetingMinutesMapper.selectOne(
                new LambdaQueryWrapper<MeetingMinutes>().eq(MeetingMinutes::getMeetingId, corruptId))).isNull();

        // 阶段 B: M3 正常归档，但清空 WHISPER_API_KEY 使 M5 失败 -> 验证 MP4 视频回放不受任何影响
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setApiKey("");

        long validId = createAndUploadShortMeeting(login.getToken(), "Whisper故障隔离恢复会议", 60, true);
        MeetingMinutes failedMin = awaitMinutesStatus(validId, MinutesPipelineService.STATUS_FAILED, 5000);
        assertThat(failedMin).isNotNull();
        assertThat(meetingRecordMapper.selectById(validId).getMeetingStatus()).isEqualTo(MeetingService.STATUS_COMPLETED);

        mockMvc.perform(get("/api/meetings/{id}/video", validId)
                        .header("token", login.getToken())
                        .header(HttpHeaders.RANGE, "bytes=0-255"))
                .andExpect(status().isPartialContent());

        // 恢复 Whisper 配置后点击「重新转录」-> 复用已归档 WAV 一键恢复成功
        String recoverJson = "{\"language\":\"zh\",\"text\":\"故障恢复后成功转写。\",\"segments\":[{\"id\":0,\"start\":0,\"end\":2,\"text\":\"故障恢复后成功转写。\"}]}";
        String recoverUrl = startMockOpenAiServer(200, recoverJson, 0, 200, "{}");
        meetingProperties.getWhisper().getApi().setBaseUrl(recoverUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-recovered");

        mockMvc.perform(post("/api/minutes/{meetingId}/retranscribe", validId)
                        .header("token", login.getToken()))
                .andExpect(jsonPath("$.code").value(200));

        MeetingMinutes recovered = awaitMinutesStatus(validId, MinutesPipelineService.STATUS_COMPLETED, 5000);
        assertThat(recovered).isNotNull();
        assertThat(recovered.getContent()).contains("故障恢复后成功转写");
        if (recovered.getFilePath() != null) {
            trackFileForCleanup(storageConfig.resolveSafePath(recovered.getFilePath()));
        }
        assertThat(recovered.getErrorMsg()).as("M5-TC-04 重转成功时错误字段应清空").isNull();
    }

    @Test
    @DisplayName("IT-18 & IT-19 (M1~M6 全链路闭环与双用户 11 触点横向越权隔离矩阵)")
    void it18And19_endToEndFullLifecycleAndCrossTenantSecurityMatrix() throws Exception {
        String whisperJson = "{\"language\":\"zh\",\"text\":\"用户A专属核心预算数据。\",\"segments\":[{\"id\":0,\"start\":0,\"end\":2,\"text\":\"用户A专属核心预算数据。\"}]}";
        String mockUrl = startMockOpenAiServer(200, whisperJson, 0, 200, "{}");
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-e2e");
        meetingProperties.getLlm().setEnabled(false);

        // 用户 A 走完注册 -> 登录 -> 月度+年度充值 -> 发起长会议录制上传 -> Whisper 落盘 -> 检索 -> 导出全闭环
        LoginVO userA = registerAndLoginTestUser("it18_userA");
        mockMvc.perform(post("/api/membership/recharge").header("token", userA.getToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planCode\":\"MONTH\"}"))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/api/membership/recharge").header("token", userA.getToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planCode\":\"YEAR\"}"))
                .andExpect(jsonPath("$.data.user.remainingDays").value(150));

        long meetingA = createAndUploadShortMeeting(userA.getToken(), "用户A全闭环会议", 900, true);
        MeetingMinutes minA = awaitMinutesStatus(meetingA, MinutesPipelineService.STATUS_COMPLETED, 6000);
        assertThat(minA).isNotNull();
        if (minA.getFilePath() != null) {
            trackFileForCleanup(storageConfig.resolveSafePath(minA.getFilePath()));
        }

        // IT-19: 注册登录用户 B，对用户 A 资源执行 11 个触点全方位越权探测
        LoginVO userB = registerAndLoginTestUser("it19_userB");

        // 列表与搜索返回 0 条
        mockMvc.perform(get("/api/membership/logs").header("token", userB.getToken()))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/api/meetings").header("token", userB.getToken()))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/api/minutes").header("token", userB.getToken()))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/api/minutes/search").header("token", userB.getToken()).param("keyword", "核心预算数据"))
                .andExpect(jsonPath("$.data.totalMeetings").value(0));

        // 指定 meetingA ID 的全部跨模块操作一律拦截 403
        mockMvc.perform(get("/api/meetings/{id}", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/meetings/{id}/video", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/meetings/{id}/audio", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(multipart("/api/meetings/{id}/upload", meetingA)
                        .file(new MockMultipartFile("file", "x.webm", "video/webm", new byte[]{1, 2}))
                        .header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/minutes/{id}", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/minutes/{id}/progress", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(post("/api/minutes/{id}/retranscribe", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(put("/api/minutes/{id}", meetingA).header("token", userB.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"越权修改\",\"summaryMd\":\"\",\"content\":\"\"}"))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/minutes/{id}/export", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(delete("/api/meetings/{id}", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));

        // 用户 A 安全退出闭环
        mockMvc.perform(post("/api/auth/logout").header("token", userA.getToken()))
                .andExpect(jsonPath("$.code").value(200));
    }

    private long createAndUploadShortMeeting(String token, String title, int plannedSec, boolean withAudio) throws Exception {
        String startResp = mockMvc.perform(post("/api/meetings/start")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", title,
                                "plannedDurationSec", plannedSec
                        ))))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long meetingId = parseResultJson(startResp).path("data").path("id").asLong();

        MockMultipartFile filePart = new MockMultipartFile(
                "file", "rec.webm", "video/webm", synthesizeWebmBytes(1, withAudio));
        String upResp = mockMvc.perform(multipart("/api/meetings/{id}/upload", meetingId)
                        .file(filePart)
                        .param("actualDurationSec", "2")
                        .header("token", token))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode data = parseResultJson(upResp).path("data");
        trackFileForCleanup(storageConfig.resolveSafePath(data.path("videoPath").asText()));
        trackFileForCleanup(storageConfig.resolveSafePath(data.path("audioPath").asText()));
        return meetingId;
    }

}
