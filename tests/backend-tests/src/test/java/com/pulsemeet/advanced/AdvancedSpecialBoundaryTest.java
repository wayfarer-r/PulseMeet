package com.pulsemeet.advanced;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.dto.StartMeetingRequest;
import com.pulsemeet.dto.UpdateMinutesRequest;
import com.pulsemeet.engine.summary.LlmSummaryService;
import com.pulsemeet.engine.whisper.TranscriptSegment;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.entity.MemberRechargeLog;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.service.MeetingService;
import com.pulsemeet.service.MembershipService;
import com.pulsemeet.service.MinutesPipelineService;
import com.pulsemeet.service.MinutesSearchService;
import com.pulsemeet.sse.MinutesProgressSseManager;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import com.pulsemeet.vo.MeetingVO;
import com.pulsemeet.vo.MinutesDetailVO;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("第三阶段：高级专项与深层异常边界测试套件（ADV-01 ~ ADV-16 后端专项）")
class AdvancedSpecialBoundaryTest extends BaseIntegrationTestSupport {

    @Autowired
    private MeetingService meetingService;
    @Autowired
    private MembershipService membershipService;
    @Autowired
    private MinutesSearchService minutesSearchService;
    @Autowired
    private MinutesPipelineService minutesPipelineService;
    @Autowired
    private LlmSummaryService llmSummaryService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private MinutesProgressSseManager progress;

    private String savedWhisperMode;
    private String savedWhisperBaseUrl;
    private String savedWhisperApiKey;
    private boolean savedLlmEnabled;
    private String savedLlmBaseUrl;
    private String savedLlmApiKey;

    @BeforeEach
    void backupProps() {
        savedWhisperMode = meetingProperties.getWhisper().getMode();
        savedWhisperBaseUrl = meetingProperties.getWhisper().getApi().getBaseUrl();
        savedWhisperApiKey = meetingProperties.getWhisper().getApi().getApiKey();
        savedLlmEnabled = meetingProperties.getLlm().isEnabled();
        savedLlmBaseUrl = meetingProperties.getLlm().getBaseUrl();
        savedLlmApiKey = meetingProperties.getLlm().getApiKey();
    }

    @AfterEach
    void restoreProps() {
        meetingProperties.getWhisper().setMode(savedWhisperMode);
        meetingProperties.getWhisper().getApi().setBaseUrl(savedWhisperBaseUrl);
        meetingProperties.getWhisper().getApi().setApiKey(savedWhisperApiKey);
        meetingProperties.getLlm().setEnabled(savedLlmEnabled);
        meetingProperties.getLlm().setBaseUrl(savedLlmBaseUrl);
        meetingProperties.getLlm().setApiKey(savedLlmApiKey);
    }

    @Test
    @DisplayName("ADV-01: 含 Whisper 时间戳分段(segments)的纪要在线编辑正文(content)后，本地归档与导出四端一致性测试")
    void adv01_editingContentOnSegmentedMinutesMustSyncLocalArchiveAndExports() throws Exception {
        LoginVO login = registerAndLoginTestUser("adv01");
        Long uid = login.getUser().getId();

        StartMeetingRequest start = new StartMeetingRequest();
        start.setTitle("分段纪要编辑一致性测试");
        start.setPlannedDurationSec(120);
        MeetingVO meeting = meetingService.startMeeting(uid, start);

        // 先模拟 Whisper 生成了带 segments_json 的初始纪要
        UpdateMinutesRequest initReq = new UpdateMinutesRequest();
        initReq.setTitle("分段纪要编辑一致性测试");
        initReq.setSummaryMd("## 会议摘要\n初始摘要");
        initReq.setContent("旧的第一句语音。\n旧的第二句语音。");
        initReq.setSegments(List.of(
                TranscriptSegment.builder().id(0).startSec(0.0).endSec(3.5).text("旧的第一句语音。").build(),
                TranscriptSegment.builder().id(1).startSec(3.5).endSec(7.0).text("旧的第二句语音。").build()
        ));
        MinutesDetailVO initial = minutesSearchService.updateMinutes(uid, meeting.getId(), initReq);
        trackFileForCleanup(storageConfig.resolveSafePath(initial.getFilePath()));

        // 模拟前端 MinutesCenterView.vue 在线编辑：仅提交修改后的 title / summaryMd / content（不传 segments）
        mockMvc.perform(put("/api/minutes/{meetingId}", meeting.getId())
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "分段纪要编辑一致性测试",
                                "summaryMd", "## 会议摘要\n修订后摘要",
                                "content", "用户在线修订后的全新逐字稿，包含补充决议Delta。"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 核验本地归档 .md 与导出 MD / TXT 均必须包含最新编辑的“补充决议Delta”
        Path localMd = storageConfig.resolveSafePath(initial.getFilePath());
        String localMdContent = Files.readString(localMd, StandardCharsets.UTF_8);
        String exportedMd = mockMvc.perform(get("/api/minutes/{id}/export", meeting.getId())
                        .param("format", "md").header("token", login.getToken()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String exportedTxt = mockMvc.perform(get("/api/minutes/{id}/export", meeting.getId())
                        .param("format", "txt").header("token", login.getToken()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(meetingMinutesMapper.selectById(initial.getId()).getContent()).contains("补充决议Delta");
        mockMvc.perform(get("/api/minutes/search").param("keyword", "补充决议Delta")
                        .header("token", login.getToken()))
                .andExpect(jsonPath("$.data.items[0].meetingId").value(meeting.getId()))
                .andExpect(jsonPath("$.data.items[0].matchCount").value(1));
        assertAll("编辑后的归档与两种导出应同步",
                () -> assertThat(localMdContent).as("本地归档").contains("补充决议Delta").doesNotContain("旧的第一句"),
                () -> assertThat(exportedMd).as("MD 导出").contains("补充决议Delta").doesNotContain("旧的第一句"),
                () -> assertThat(exportedTxt).as("TXT 导出").contains("补充决议Delta").doesNotContain("旧的第一句"));
    }

    @Test
    @DisplayName("ADV-02: 会议状态机防非法跃迁与防重复上传产生孤儿媒体文件测试")
    void adv02_stateMachinePreventsReuploadOnCompletedOrCancelledMeetings() throws Exception {
        LoginVO login = registerAndLoginTestUser("adv02");
        byte[] webm = synthesizeWebmBytes(1, true);

        // 场景 A：对已取消（status=3）的会议调用 upload，不应被非法复活为已完成（status=2）
        String cancelStart = mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"已取消会议防重入\",\"plannedDurationSec\":60}"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long cancelledId = parseResultJson(cancelStart).path("data").path("id").asLong();
        mockMvc.perform(post("/api/meetings/{id}/cancel", cancelledId).header("token", login.getToken()))
                .andExpect(jsonPath("$.code").value(200));

        String reuploadCancelResp = mockMvc.perform(multipart("/api/meetings/{id}/upload", cancelledId)
                        .file(new MockMultipartFile("file", "late.webm", "video/webm", webm))
                        .header("token", login.getToken()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode cancelUploadRoot = parseResultJson(reuploadCancelResp);
        if (cancelUploadRoot.path("data").hasNonNull("videoPath")) {
            trackFileForCleanup(storageConfig.resolveSafePath(cancelUploadRoot.path("data").path("videoPath").asText()));
        }
        if (cancelUploadRoot.path("data").hasNonNull("audioPath")) {
            trackFileForCleanup(storageConfig.resolveSafePath(cancelUploadRoot.path("data").path("audioPath").asText()));
        }

        // 场景 B：对已归档（status=2）的会议再次调用 upload，不应在磁盘遗留第一版孤儿文件
        String doneStart = mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"已归档会议防重入\",\"plannedDurationSec\":60}"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long doneId = parseResultJson(doneStart).path("data").path("id").asLong();

        String firstUp = mockMvc.perform(multipart("/api/meetings/{id}/upload", doneId)
                        .file(new MockMultipartFile("file", "first.webm", "video/webm", webm))
                        .header("token", login.getToken()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Path firstMp4 = storageConfig.resolveSafePath(parseResultJson(firstUp).path("data").path("videoPath").asText());
        Path firstWav = storageConfig.resolveSafePath(parseResultJson(firstUp).path("data").path("audioPath").asText());
        trackFileForCleanup(firstMp4);
        trackFileForCleanup(firstWav);

        Thread.sleep(1100); // 跨秒使第二次生成的文件名时间戳不同
        String secondUp = mockMvc.perform(multipart("/api/meetings/{id}/upload", doneId)
                        .file(new MockMultipartFile("file", "second.webm", "video/webm", webm))
                        .header("token", login.getToken()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode secondRoot = parseResultJson(secondUp);
        if (secondRoot.path("data").hasNonNull("videoPath")) {
            trackFileForCleanup(storageConfig.resolveSafePath(secondRoot.path("data").path("videoPath").asText()));
        }
        if (secondRoot.path("data").hasNonNull("audioPath")) {
            trackFileForCleanup(storageConfig.resolveSafePath(secondRoot.path("data").path("audioPath").asText()));
        }

        MeetingRecord beforeCancel = meetingRecordMapper.selectById(doneId);
        mockMvc.perform(post("/api/meetings/{id}/cancel", doneId).header("token", login.getToken()));
        MeetingRecord afterCancel = meetingRecordMapper.selectById(doneId);
        assertAll("终态会议与重复上传",
                () -> assertThat(cancelUploadRoot.path("code").asInt()).as("取消后上传").isNotEqualTo(200),
                () -> assertThat(meetingRecordMapper.selectById(cancelledId).getMeetingStatus())
                        .as("取消后状态").isEqualTo(MeetingService.STATUS_FAILED),
                () -> assertThat(afterCancel.getMeetingStatus()).as("已归档会议取消").isEqualTo(MeetingService.STATUS_COMPLETED),
                () -> assertThat(afterCancel.getVideoPath()).isEqualTo(beforeCancel.getVideoPath()),
                () -> assertThat(afterCancel.getAudioPath()).isEqualTo(beforeCancel.getAudioPath()),
                () -> assertThat(storageConfig.resolveSafePath(afterCancel.getVideoPath())).isNotEmptyFile(),
                () -> assertThat(storageConfig.resolveSafePath(afterCancel.getAudioPath())).isNotEmptyFile(),
                () -> assertThat(firstMp4.equals(storageConfig.resolveSafePath(afterCancel.getVideoPath())) || !Files.exists(firstMp4))
                        .as("首版 MP4 仍有引用或已清理，第二次上传 code=%s", secondRoot.path("code")).isTrue(),
                () -> assertThat(firstWav.equals(storageConfig.resolveSafePath(afterCancel.getAudioPath())) || !Files.exists(firstWav))
                        .as("首版 WAV 仍有引用或已清理，第二次上传 code=%s", secondRoot.path("code")).isTrue());
    }

    @Test
    @DisplayName("ADV-03: 模拟支付并发双请求同时充值（+30天 与 +90天）防天数覆盖丢失测试")
    void adv03_concurrentDoubleRechargeMustNotLoseAccumulatedDays() throws Exception {
        LoginVO login = registerAndLoginTestUser("adv03");
        Long uid = login.getUser().getId();
        LocalDateTime baseNow = LocalDateTime.of(2026, 12, 15, 10, 0, 0);

        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Void> taskMonth = () -> {
                startGate.await();
                membershipService.rechargeAt(uid, "MONTH", baseNow);
                return null;
            };
            Callable<Void> taskQuarter = () -> {
                startGate.await();
                membershipService.rechargeAt(uid, "QUARTER", baseNow);
                return null;
            };

            Future<Void> f1 = pool.submit(taskMonth);
            Future<Void> f2 = pool.submit(taskQuarter);
            startGate.countDown();
            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        List<MemberRechargeLog> logs = rechargeLogMapper.selectList(
                new LambdaQueryWrapper<MemberRechargeLog>().eq(MemberRechargeLog::getUserId, uid));
        SysUser finalUser = sysUserMapper.selectById(uid);
        long actualTotalDays = Duration.between(baseNow, finalUser.getMemberEndTime()).toDays();

        assertThat(logs).hasSize(2);
        assertThat(actualTotalDays)
                .as("写入 2 笔充值流水（30天+90天）时，会员截止时间必须精确累加 +120 天，不得因并发脏读覆盖丢失天数")
                .isEqualTo(120L);
    }

    @Test
    @DisplayName("ADV-04: Whisper 异步转录进行中（status=1）执行删除会议竞态防孤儿 .md 文件残留测试")
    void adv04_deletingMeetingDuringActiveWhisperTranscriptionMustNotLeaveOrphanMarkdown() throws Exception {
        String whisperJson = "{\"language\":\"zh\",\"text\":\"竞态测试语音。\",\"segments\":[{\"id\":0,\"start\":0,\"end\":2,\"text\":\"竞态测试语音。\"}]}";
        // 阻塞模拟响应，在 Whisper 请求已到达后删除会议。
        String mockUrl = startMockOpenAiServer(200, whisperJson, 10_000, 200, "{}");
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-race");
        meetingProperties.getLlm().setEnabled(false);

        LoginVO login = registerAndLoginTestUser("adv04");
        String startResp = mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"转录中删除竞态会议\",\"plannedDurationSec\":60}"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long meetingId = parseResultJson(startResp).path("data").path("id").asLong();

        MockMultipartFile filePart = new MockMultipartFile("file", "race.webm", "video/webm", synthesizeWebmBytes(1, true));
        String upResp = mockMvc.perform(multipart("/api/meetings/{id}/upload", meetingId)
                        .file(filePart)
                        .header("token", login.getToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = parseResultJson(upResp).path("data");
        trackFileForCleanup(storageConfig.resolveSafePath(data.path("videoPath").asText()));
        trackFileForCleanup(storageConfig.resolveSafePath(data.path("audioPath").asText()));

        awaitWhisperRequest();
        try {
            assertThat(progress.getLatestSnapshot(meetingId).getPercent()).isBetween(40, 65);
            mockMvc.perform(delete("/api/meetings/{id}", meetingId).header("token", login.getToken()))
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(meetingRecordMapper.selectById(meetingId)).isNull();
        } finally {
            releaseWhisperResponse();
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> {
            var snapshot = progress.getLatestSnapshot(meetingId);
            return snapshot == null || snapshot.getPercent() == 100;
        });

        List<Path> orphanMdFiles = new ArrayList<>();
        try (var stream = Files.list(storageConfig.getMinutesDir())) {
            stream.filter(p -> p.getFileName().toString().startsWith("minutes_" + meetingId + "_"))
                    .forEach(p -> {
                        orphanMdFiles.add(p);
                        trackFileForCleanup(p);
                    });
        }

        assertThat(orphanMdFiles)
                .as("已删除的会议在后台异步转录线程结束时不得在 minutes/ 目录反向写出孤儿 .md 文件")
                .isEmpty();
    }

    @Test
    @DisplayName("ADV-05: Windows 文件句柄读取（HTTP 206 视频流）后立即删除会议的物理文件彻底清理测试")
    void adv05_deleteImmediatelyAfterRangeVideoStreamRemovesPhysicalFilesOnWindows() throws Exception {
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setApiKey("");

        LoginVO login = registerAndLoginTestUser("adv05");
        String startResp = mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Windows句柄删除测试\",\"plannedDurationSec\":60}"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long meetingId = parseResultJson(startResp).path("data").path("id").asLong();

        String upResp = mockMvc.perform(multipart("/api/meetings/{id}/upload", meetingId)
                        .file(new MockMultipartFile("file", "win.webm", "video/webm", synthesizeWebmBytes(1, true)))
                        .header("token", login.getToken()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Path mp4 = storageConfig.resolveSafePath(parseResultJson(upResp).path("data").path("videoPath").asText());
        Path wav = storageConfig.resolveSafePath(parseResultJson(upResp).path("data").path("audioPath").asText());
        trackFileForCleanup(mp4);
        trackFileForCleanup(wav);

        // 读取 Range 视频流后立即删除
        mockMvc.perform(get("/api/meetings/{id}/video", meetingId)
                        .header("token", login.getToken())
                        .header(HttpHeaders.RANGE, "bytes=0-1023"))
                .andExpect(status().isPartialContent());

        mockMvc.perform(delete("/api/meetings/{id}", meetingId).header("token", login.getToken()))
                .andExpect(jsonPath("$.code").value(200));

        assertThat(Files.exists(mp4)).isFalse();
        assertThat(Files.exists(wav)).isFalse();
    }

    @Test
    @DisplayName("ADV-06: MySQL IN BOOLEAN MODE 布尔检索特殊操作符容错防 HTTP 500 语法崩溃测试")
    void adv06_booleanModeSpecialOperatorsMustNotCauseHttp500SqlSyntaxError() throws Exception {
        LoginVO login = registerAndLoginTestUser("adv06");
        createQuickMinutes(login.getUser().getId(), "C++ 高性能音视频专题", "讨论 C++ 与 @张伟 负责的 100* 性能目标");

        String[] riskyKeywords = {"C++", "+待办", "-预算", "100*", "(架构评审", "\"预算", "@张伟"};
        List<String> crashedKeywords = new ArrayList<>();

        for (String kw : riskyKeywords) {
            MvcResult res = mockMvc.perform(get("/api/minutes/search")
                            .header("token", login.getToken())
                            .param("keyword", kw))
                    .andReturn();
            int httpStatus = res.getResponse().getStatus();
            int bizCode = parseResultJson(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("code").asInt();
            if (httpStatus != 200 || bizCode != 200) {
                crashedKeywords.add(kw + " -> HTTP " + httpStatus + " / code=" + bizCode);
            }
        }

        assertThat(crashedKeywords)
                .as("所有布尔检索元字符输入均应优雅容错返回 code=200，不得触发 SQL 语法报错 500")
                .isEmpty();
    }

    @Test
    @DisplayName("ADV-07: SQL LIKE 通配符 % 与 _ 字面量转义及命中计数一致性测试")
    void adv07_likeWildcardsPercentAndUnderscoreMustBeEscapedAsLiterals() throws Exception {
        LoginVO login = registerAndLoginTestUser("adv07");
        Long uid = login.getUser().getId();

        createQuickMinutes(uid, "季度目标复盘会", "本季度核心指标达成率 85%，表现良好。");
        createQuickMinutes(uid, "常规技术分享会", "全程仅讨论纯中文架构演进，无任何百分号或下划线符号。");
        createQuickMinutes(uid, "常规行政周例会", "讨论办公用品采购，同样无任何特殊通配符号。");

        // 搜索 "%" 应当仅召回真正包含 '%' 的那 1 篇纪要，不得误召回另外 2 篇无关纪要
        String pctResp = mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "%"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        int pctTotalMeetings = parseResultJson(pctResp).path("data").path("totalMeetings").asInt();

        // 搜索 "_" 当库中 3 篇均不含 '_' 时应当返回 0 篇
        String underResp = mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "_"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        int underTotalMeetings = parseResultJson(underResp).path("data").path("totalMeetings").asInt();

        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken()).param("keyword", "85%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalMeetings").value(1))
                .andExpect(jsonPath("$.data.items[0].matchCount").value(1));
        assertAll("按字面量匹配并统计",
                () -> assertThat(pctTotalMeetings).as("百分号命中场次").isEqualTo(1),
                () -> assertThat(parseResultJson(pctResp).at("/data/totalMatches").asInt()).isEqualTo(1),
                () -> assertThat(underTotalMeetings).as("下划线命中场次").isZero(),
                () -> assertThat(parseResultJson(underResp).at("/data/totalMatches").asInt()).isZero());
    }

    @Test
    @DisplayName("ADV-08: 跨零点（跨日）会议按会议开始日期筛选基准一致性与反向日期容错测试")
    void adv08_crossMidnightMeetingDateFilterConsistencyAndReversedDateRange() throws Exception {
        LoginVO login = registerAndLoginTestUser("adv08");
        Long uid = login.getUser().getId();

        MinutesDetailVO detail = createQuickMinutes(uid, "跨零点深夜上线评审会", "23:56开始录制，次日00:03归档生成纪要");

        // 模拟会议在 2026-12-10 23:56:00 开始，但在 2026-12-11 00:03:00 完成纪要入库
        jdbcTemplate.update("UPDATE meeting_record SET start_time = '2026-12-10 23:56:00', end_time = '2026-12-11 00:03:00' WHERE id = ?",
                detail.getMeetingId());
        jdbcTemplate.update("UPDATE meeting_minutes SET create_time = '2026-12-11 00:03:00' WHERE id = ?",
                detail.getId());

        // 1. 反向日期区间（startDate > endDate）优雅返回 0 条不抛 500
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("startDate", "2026-12-16")
                        .param("endDate", "2026-12-10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.totalMeetings").value(0));

        // 2. 按前端列表卡片展示的会议开始日期（2026-12-10）筛选
        String crossDayResp = mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("startDate", "2026-12-10")
                        .param("endDate", "2026-12-10"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        int matchedByMeetingDate = parseResultJson(crossDayResp).path("data").path("totalMeetings").asInt();

        assertThat(matchedByMeetingDate)
                .as("卡片展示会议日期为 2026-12-10 23:56，用户筛选 2026-12-10 当日会议时应能一致召回")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("ADV-11: 多任务并发重转下的双线程池背压与主 Web 查询接口无阻塞隔离压测")
    void adv11_threadPoolBackpressureDoesNotBlockWebQueries() throws Exception {
        String whisperJson = "{\"language\":\"zh\",\"text\":\"并发线程池压测。\",\"segments\":[{\"id\":0,\"start\":0,\"end\":2,\"text\":\"并发线程池压测。\"}]}";
        String mockUrl = startMockOpenAiServer(200, whisperJson, 250, 200, "{}");
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-pool");
        meetingProperties.getLlm().setEnabled(false);

        LoginVO login = registerAndLoginTestUser("adv11");
        byte[] webm = synthesizeWebmBytes(1, true);
        List<Long> meetingIds = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            String s = mockMvc.perform(post("/api/meetings/start")
                            .header("token", login.getToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"并发压测会议" + i + "\",\"plannedDurationSec\":60}"))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long mid = parseResultJson(s).path("data").path("id").asLong();
            meetingIds.add(mid);

            String up = mockMvc.perform(multipart("/api/meetings/{id}/upload", mid)
                            .file(new MockMultipartFile("file", "p" + i + ".webm", "video/webm", webm))
                            .header("token", login.getToken()))
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            trackFileForCleanup(storageConfig.resolveSafePath(parseResultJson(up).path("data").path("videoPath").asText()));
            trackFileForCleanup(storageConfig.resolveSafePath(parseResultJson(up).path("data").path("audioPath").asText()));
        }

        // 在 4 个异步 Whisper 任务排队/执行期间，Web 查询与健康探针应毫秒级正常响应
        long t0 = System.currentTimeMillis();
        mockMvc.perform(get("/api/health")).andExpect(status().isOk());
        mockMvc.perform(get("/api/minutes/search").header("token", login.getToken())).andExpect(status().isOk());
        assertThat(System.currentTimeMillis() - t0).isLessThan(1500L);

        // 等待全部任务完成并登记生成的 .md 文件以便测试后清理
        for (Long mid : meetingIds) {
            MeetingMinutes m = awaitMinutesStatus(mid, MinutesPipelineService.STATUS_COMPLETED, 8000);
            Path markdown = storageConfig.resolveSafePath(m.getFilePath());
            trackFileForCleanup(markdown);
            assertThat(markdown).isNotEmptyFile();
        }
    }

    @Test
    @DisplayName("ADV-13 & ADV-14: 双凭证（Header vs Cookie）优先级验证及同账号双终端登录单端退出连带影响验证")
    void adv13And14_dualCredentialPriorityAndMultiTerminalLogoutImpact() throws Exception {
        LoginVO userA = registerAndLoginTestUser("adv13_A");
        LoginVO userB = registerAndLoginTestUser("adv13_B");

        // ADV-13: 同时携带用户 A 的 Header token 与用户 B 的 Cookie token，Sa-Token 严格优先读取 Header token 归属用户 A
        mockMvc.perform(get("/api/auth/me")
                        .header("token", userA.getToken())
                        .cookie(new Cookie("token", userB.getToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userA.getUser().getId()));

        // ADV-14: 同一账号在终端 1 与终端 2 并发登录（is-share=false 生成两个独立 token）
        var multiUser = registerTestUser("adv14_multi", "Pulse123", "多端用户", "13800138099");
        String login1 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", multiUser.getUsername(), "password", "Pulse123"))))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String login2 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", multiUser.getUsername(), "password", "Pulse123"))))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String tokenTerminal1 = parseResultJson(login1).path("data").path("token").asText();
        String tokenTerminal2 = parseResultJson(login2).path("data").path("token").asText();
        assertThat(tokenTerminal1).isNotEqualTo(tokenTerminal2);

        // 终端 1 点击退出登录，核验正在开会的终端 2 会话是否受保护不被连带踢下线
        mockMvc.perform(post("/api/auth/logout").header("token", tokenTerminal1))
                .andExpect(jsonPath("$.code").value(200));

        MvcResult term2Check = mockMvc.perform(get("/api/auth/me").header("token", tokenTerminal2)).andReturn();
        assertThat(term2Check.getResponse().getStatus())
                .as("同账号双终端并发登录（is-concurrent=true, is-share=false）下，终端 1 退出仅应销毁当前 Token，不应将正在录制会议的终端 2 强制踢出（401）")
                .isEqualTo(200);
    }

    @Test
    @DisplayName("ADV-16: 超长逐字稿（15,000字）LLM 自动安全截断及 Whisper 接口故障后一键重转恢复")
    void adv16_longTranscriptLlmTruncationAndWhisperFaultRecovery() throws Exception {
        String llmResp = """
                {
                  "choices": [{"message": {"content": "## 会议摘要\\n长文截断提炼成功。\\n\\n## 核心结论\\n稳定。\\n\\n## 待办事项\\n- [ ] 归档"}}]
                }
                """;
        String mockUrl = startMockOpenAiServer(504, "Gateway Timeout", 0, 200, llmResp);
        meetingProperties.getLlm().setEnabled(true);
        meetingProperties.getLlm().setBaseUrl(mockUrl);
        meetingProperties.getLlm().setApiKey("sk-llm-trunc");

        // 1. 构造 15,000 字超长逐字稿 -> 验证发送给 LLM 的请求体已被安全截断并附带截断标记
        String hugeTranscript = "架构评审讨论内容片段。".repeat(1500); // 15,000 字
        String summary = llmSummaryService.generateSummaryMarkdown("超长会议压测", hugeTranscript, List.of());
        assertThat(summary).contains("长文截断提炼成功");
        assertThat(lastLlmRequestBody).contains("（内容较长，后续已截断）");

        // 2. Whisper 上游返回 504 超时异常 -> 状态安全置为 3；上游恢复 200 后重转成功置为 2
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-timeout-test");

        LoginVO login = registerAndLoginTestUser("adv16");
        String s = mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"超时恢复测试会议\",\"plannedDurationSec\":60}"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long mid = parseResultJson(s).path("data").path("id").asLong();

        String up = mockMvc.perform(multipart("/api/meetings/{id}/upload", mid)
                        .file(new MockMultipartFile("file", "t.webm", "video/webm", synthesizeWebmBytes(1, true)))
                        .header("token", login.getToken()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        trackFileForCleanup(storageConfig.resolveSafePath(parseResultJson(up).path("data").path("videoPath").asText()));
        trackFileForCleanup(storageConfig.resolveSafePath(parseResultJson(up).path("data").path("audioPath").asText()));

        // 等待首次 504 失败落库
        MeetingMinutes afterTimeout = awaitMinutesStatus(mid, MinutesPipelineService.STATUS_FAILED, 5000);

        // 上游恢复正常 200 -> 调用 retranscribe 恢复成功
        String okWhisper = "{\"language\":\"zh\",\"text\":\"超时恢复后转写完成。\",\"segments\":[{\"id\":0,\"start\":0,\"end\":2,\"text\":\"超时恢复后转写完成。\"}]}";
        String recoveredUrl = startMockOpenAiServer(200, okWhisper, 0, 200, llmResp);
        meetingProperties.getWhisper().getApi().setBaseUrl(recoveredUrl);
        meetingProperties.getLlm().setBaseUrl(recoveredUrl);

        minutesPipelineService.executePipeline(mid);
        MeetingMinutes recovered = meetingMinutesMapper.selectById(afterTimeout.getId());
        assertThat(recovered.getTranscribeStatus()).isEqualTo(MinutesPipelineService.STATUS_COMPLETED);
        assertThat(recovered.getContent()).contains("超时恢复后转写完成");
        if (recovered.getFilePath() != null) {
            trackFileForCleanup(storageConfig.resolveSafePath(recovered.getFilePath()));
        }
    }

    private MinutesDetailVO createQuickMinutes(Long userId, String title, String content) {
        StartMeetingRequest start = new StartMeetingRequest();
        start.setTitle(title);
        start.setPlannedDurationSec(60);
        MeetingVO m = meetingService.startMeeting(userId, start);

        UpdateMinutesRequest req = new UpdateMinutesRequest();
        req.setTitle(title);
        req.setSummaryMd("## 摘要\n" + title);
        req.setContent(content);
        MinutesDetailVO detail = minutesSearchService.updateMinutes(userId, m.getId(), req);
        if (detail.getFilePath() != null) {
            trackFileForCleanup(storageConfig.resolveSafePath(detail.getFilePath()));
        }
        return detail;
    }
}
