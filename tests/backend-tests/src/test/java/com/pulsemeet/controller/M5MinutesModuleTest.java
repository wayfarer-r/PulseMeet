package com.pulsemeet.controller;

import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.engine.FFmpegService;
import com.pulsemeet.engine.whisper.ApiWhisperStrategy;
import com.pulsemeet.engine.whisper.LocalWhisperStrategy;
import com.pulsemeet.engine.whisper.TranscriptionResult;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.service.MeetingService;
import com.pulsemeet.service.MinutesPipelineService;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("M5 会议纪要模块（Whisper 双引擎、LLM/规则摘要降级、SSE 与双重持久化）专项测试")
class M5MinutesModuleTest extends BaseIntegrationTestSupport {

    @Autowired
    private ApiWhisperStrategy apiWhisperStrategy;
    @Autowired
    private LocalWhisperStrategy localWhisperStrategy;
    @Autowired
    private MinutesPipelineService minutesPipelineService;
    @Autowired
    private FFmpegService ffmpegService;

    private String savedWhisperMode;
    private String savedWhisperBaseUrl;
    private String savedWhisperApiKey;
    private String savedLocalModelPath;
    private boolean savedLlmEnabled;
    private String savedLlmBaseUrl;
    private String savedLlmApiKey;

    @BeforeEach
    void backupEngineProperties() {
        savedWhisperMode = meetingProperties.getWhisper().getMode();
        savedWhisperBaseUrl = meetingProperties.getWhisper().getApi().getBaseUrl();
        savedWhisperApiKey = meetingProperties.getWhisper().getApi().getApiKey();
        savedLocalModelPath = meetingProperties.getWhisper().getLocal().getModelPath();
        savedLlmEnabled = meetingProperties.getLlm().isEnabled();
        savedLlmBaseUrl = meetingProperties.getLlm().getBaseUrl();
        savedLlmApiKey = meetingProperties.getLlm().getApiKey();
    }

    @AfterEach
    void restoreEngineProperties() {
        meetingProperties.getWhisper().setMode(savedWhisperMode);
        meetingProperties.getWhisper().getApi().setBaseUrl(savedWhisperBaseUrl);
        meetingProperties.getWhisper().getApi().setApiKey(savedWhisperApiKey);
        meetingProperties.getWhisper().getLocal().setModelPath(savedLocalModelPath);
        meetingProperties.getLlm().setEnabled(savedLlmEnabled);
        meetingProperties.getLlm().setBaseUrl(savedLlmBaseUrl);
        meetingProperties.getLlm().setApiKey(savedLlmApiKey);
    }

    @Test
    @DisplayName("M5-TC-01: OpenAI Whisper 云端 API 模式真实 HTTP 调用解析及无 segments 分句兜底")
    void m5Tc01_apiWhisperRealHttpTranscribeAndFallbackSegments() throws Exception {
        String verboseJson = """
                {
                  "language": "zh",
                  "text": "今天评审系统架构方案。李明负责明天提交压测报告。",
                  "segments": [
                    {"id": 0, "start": 0.0, "end": 4.2, "text": "今天评审系统架构方案。"},
                    {"id": 1, "start": 4.2, "end": 8.8, "text": "李明负责明天提交压测报告。"}
                  ]
                }
                """;
        String mockBaseUrl = startMockOpenAiServer(200, verboseJson, 0, 200, "{}");
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockBaseUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-mock-test-key");

        Path wav = createSampleWavFile(10001L);
        TranscriptionResult result = apiWhisperStrategy.transcribe(wav, null);
        assertThat(result.getFullText()).contains("系统架构方案");
        assertThat(result.getSegments()).hasSize(2);
        assertThat(result.getSegments().get(1).formatStartTimestamp()).isEqualTo("00:04");

        // 测试上游仅返回纯 text 无 segments 时的分句估算时间戳兜底
        TranscriptionResult fallbackRes = apiWhisperStrategy.parseVerboseJson(
                "{\"text\": \"第一句会议开场。第二句讨论预算明细！\"}", "whisper-1");
        assertThat(fallbackRes.getSegments()).hasSize(2);
        assertThat(fallbackRes.getSegments().get(0).getText()).contains("第一句会议开场");
    }

    @Test
    @DisplayName("M5-TC-02: 本地离线 Whisper 模式毫秒偏移解析与模型文件缺失明确报错校验")
    void m5Tc02_localWhisperOffsetsParseAndMissingModelError() throws Exception {
        TranscriptionResult parsed = localWhisperStrategy.parseWhisperCppJson("""
                {
                  "transcription": [
                    {"offsets": {"from": 5000, "to": 11200}, "text": "本地离线模型识别正常。"}
                  ]
                }
                """, "zh");
        assertThat(parsed.getSegments()).hasSize(1);
        assertThat(parsed.getSegments().get(0).getStartSec()).isEqualTo(5.0);
        assertThat(parsed.getSegments().get(0).formatStartTimestamp()).isEqualTo("00:05");

        // 本地模型不存在时抛出明确 TRANSCRIBE_ERROR
        Path wav = createSampleWavFile(10002L);
        meetingProperties.getWhisper().getLocal().setModelPath("./target/non_existent_ggml_model.bin");
        assertThatThrownBy(() -> localWhisperStrategy.transcribe(wav, null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ErrorCode.TRANSCRIBE_ERROR.getCode());
    }

    @Test
    @DisplayName("M5-TC-03 & M5-TC-04: LLM 结构化摘要提炼、无 Key/报错降级规则摘要及 MySQL + 本地 .md 双重持久化核验")
    void m5Tc03And04_llmSummaryFallbackAndDualPersistence() throws Exception {
        String whisperJson = """
                {
                  "language": "zh",
                  "text": "会议确定 Q4 预算审批优化目标。张伟需要明天提交最终清单。",
                  "segments": [
                    {"id": 0, "start": 0.0, "end": 5.0, "text": "会议确定 Q4 预算审批优化目标。"},
                    {"id": 1, "start": 5.0, "end": 10.5, "text": "张伟需要明天提交最终清单。"}
                  ]
                }
                """;
        String llmJson = """
                {
                  "choices": [
                    {"message": {"content": "## 会议摘要\\n聚焦 Q4 预算审批优化。\\n\\n## 核心结论\\n流程提速。\\n\\n## 待办事项\\n- [ ] 张伟明天提交最终清单"}}
                  ]
                }
                """;
        String mockUrl = startMockOpenAiServer(200, whisperJson, 0, 200, llmJson);
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-mock-whisper");
        meetingProperties.getLlm().setEnabled(true);
        meetingProperties.getLlm().setBaseUrl(mockUrl);
        meetingProperties.getLlm().setApiKey("sk-mock-llm");

        LoginVO login = registerAndLoginTestUser("m5_tc04");
        MeetingRecord rec = createArchivedMeetingRecord(login.getUser().getId(), "Q4 预算审批专题会");

        // 执行完整转录流水线（测试 LLM 成功生成 + 双重落盘）
        minutesPipelineService.executePipeline(rec.getId());

        MeetingMinutes dbMinutes = meetingMinutesMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<MeetingMinutes>()
                        .eq(MeetingMinutes::getMeetingId, rec.getId()));
        assertThat(dbMinutes).isNotNull();
        assertThat(dbMinutes.getTranscribeStatus()).isEqualTo(MinutesPipelineService.STATUS_COMPLETED);
        assertThat(dbMinutes.getContent()).contains("预算审批优化目标");
        assertThat(dbMinutes.getSummaryMd()).contains("## 核心结论");
        assertThat(dbMinutes.getFilePath()).startsWith("minutes/").endsWith(".md");

        Path mdPath = storageConfig.resolveSafePath(dbMinutes.getFilePath());
        trackFileForCleanup(mdPath);
        assertThat(Files.exists(mdPath)).isTrue();
        String diskMd = Files.readString(mdPath, StandardCharsets.UTF_8);
        assertThat(diskMd).contains("# Q4 预算审批专题会")
                .contains("**[00:05]** 张伟需要明天提交最终清单。");

        // 模拟 LLM 服务异常（HTTP 500）-> 验证优雅降级至本地规则摘要且不中断落库
        String mockFallbackUrl = startMockOpenAiServer(200, whisperJson, 0, 500, "Internal Error");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockFallbackUrl);
        meetingProperties.getLlm().setBaseUrl(mockFallbackUrl);
        minutesPipelineService.executePipeline(rec.getId());

        MeetingMinutes degraded = meetingMinutesMapper.selectById(dbMinutes.getId());
        assertThat(degraded.getTranscribeStatus()).isEqualTo(MinutesPipelineService.STATUS_COMPLETED);
        assertThat(degraded.getSummaryMd()).contains("本地规则引擎自动生成");
    }

    @Test
    @DisplayName("M5-TC-05 & M5-TC-06: SSE 实时进度订阅快照补发、手动重转恢复与并发防重锁（code=3002）")
    void m5Tc05And06_sseSnapshotRetranscribeAndConcurrencyLock() throws Exception {
        String whisperJson = "{\"language\":\"zh\",\"text\":\"重转测试成功。\",\"segments\":[{\"id\":0,\"start\":0,\"end\":3,\"text\":\"重转测试成功。\"}]}";
        String mockUrl = startMockOpenAiServer(200, whisperJson, 10_000, 200, "{}");
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setBaseUrl(mockUrl);
        meetingProperties.getWhisper().getApi().setApiKey("sk-mock-lock");
        meetingProperties.getLlm().setEnabled(false);

        LoginVO login = registerAndLoginTestUser("m5_tc06");
        MeetingRecord rec = createArchivedMeetingRecord(login.getUser().getId(), "并发重转与SSE测试");

        // 在转录开始前订阅，捕获全程进度，与下方完成后的快照对照。
        MvcResult live = mockMvc.perform(get("/api/minutes/{meetingId}/progress", rec.getId())
                        .header("token", login.getToken()))
                .andExpect(status().isOk()).andReturn();

        // 首次手动触发异步转录
        mockMvc.perform(post("/api/minutes/{meetingId}/retranscribe", rec.getId())
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        awaitWhisperRequest();
        try {
            mockMvc.perform(post("/api/minutes/{meetingId}/retranscribe", rec.getId())
                            .header("token", login.getToken()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.TRANSCRIBE_IN_PROGRESS.getCode()));
        } finally {
            releaseWhisperResponse();
        }
        MeetingMinutes completed = awaitMinutesStatus(rec.getId(), MinutesPipelineService.STATUS_COMPLETED, 5000);
        trackFileForCleanup(storageConfig.resolveSafePath(completed.getFilePath()));
        live.getAsyncResult(5000);
        String stream = live.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(stream).containsSubsequence("\"PREPARING_AUDIO\"", "\"percent\":20",
                "\"TRANSCRIBING\"", "\"percent\":40", "\"percent\":80",
                "\"SUMMARIZING\"", "\"percent\":88", "\"COMPLETED\"", "\"percent\":100");

        // M5-TC-05: 晚连订阅 SSE（通过 Cookie 鉴权）应立即补发 COMPLETED 100% 快照
        MvcResult sseRes = mockMvc.perform(get("/api/minutes/{meetingId}/progress", rec.getId())
                        .cookie(new Cookie("token", login.getToken())))
                .andExpect(status().isOk())
                .andReturn();
        sseRes.getAsyncResult(5000);
        String sseText = sseRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(sseText).containsOnlyOnce("event:progress").contains("\"COMPLETED\"", "\"percent\":100");
    }

    @Test
    @DisplayName("M5-TC-07: Whisper 未配 Key / 非法模式 / 音频缺失异常捕获并落库 status=3 与 error_msg")
    void m5Tc07_transcribeFailurePersistsStatus3AndErrorMsg() throws Exception {
        meetingProperties.getWhisper().setMode("api");
        meetingProperties.getWhisper().getApi().setApiKey(""); // 未配置 Key

        LoginVO login = registerAndLoginTestUser("m5_tc07");
        MeetingRecord rec = createArchivedMeetingRecord(login.getUser().getId(), "异常容错测试会议");

        minutesPipelineService.executePipeline(rec.getId());

        MeetingMinutes failed = meetingMinutesMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<MeetingMinutes>()
                        .eq(MeetingMinutes::getMeetingId, rec.getId()));
        assertThat(failed.getTranscribeStatus()).isEqualTo(MinutesPipelineService.STATUS_FAILED);
        assertThat(failed.getErrorMsg()).contains("未配置 Whisper API Key");

        // 非法模式配置同样安全捕获落库
        meetingProperties.getWhisper().setMode("unsupported_engine");
        minutesPipelineService.executePipeline(rec.getId());
        MeetingMinutes badMode = meetingMinutesMapper.selectById(failed.getId());
        assertThat(badMode.getTranscribeStatus()).isEqualTo(MinutesPipelineService.STATUS_FAILED);
        assertThat(badMode.getErrorMsg()).contains("不支持的 Whisper 转录模式");

        // 删除测试 WAV，验证重试失败不会影响已归档的视频。
        meetingProperties.getWhisper().setMode("api");
        Files.delete(storageConfig.resolveSafePath(rec.getAudioPath()));
        minutesPipelineService.executePipeline(rec.getId());
        MeetingMinutes missing = meetingMinutesMapper.selectById(failed.getId());
        assertThat(missing.getTranscribeStatus()).isEqualTo(MinutesPipelineService.STATUS_FAILED);
        assertThat(missing.getErrorMsg()).contains("WAV 音频文件不存在");
        assertThat(storageConfig.resolveSafePath(rec.getVideoPath())).isNotEmptyFile();
        MvcResult failedStream = mockMvc.perform(get("/api/minutes/{id}/progress", rec.getId())
                        .header("token", login.getToken()))
                .andExpect(status().isOk()).andReturn();
        failedStream.getAsyncResult(5000);
        assertThat(failedStream.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("\"FAILED\"", "\"transcribeStatus\":3", "WAV 音频文件不存在");
    }

    @Test
    @DisplayName("M5-TC-08: 在线编辑纪要标题边界校验、双重持久化同步及 .md / .txt 双格式导出")
    void m5Tc08_onlineEditValidationDualSyncAndExportMdTxt() throws Exception {
        LoginVO login = registerAndLoginTestUser("m5_tc08");
        MeetingRecord rec = createArchivedMeetingRecord(login.getUser().getId(), "初始纪要标题");

        // 标题 1 个字 -> 拦截返回 code=400
        mockMvc.perform(put("/api/minutes/{meetingId}", rec.getId())
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "短",
                                "summaryMd", "摘要",
                                "content", "正文"
                        ))))
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));

        // 合法编辑保存 -> MySQL 与本地 .md 同步生成/更新
        String saveResp = mockMvc.perform(put("/api/minutes/{meetingId}", rec.getId())
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "修订后的架构评审纪要",
                                "summaryMd", "## 会议摘要\n完成核心接口定稿。",
                                "content", "全员确认采用双引擎策略架构。"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.transcribeStatus").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String relPath = parseResultJson(saveResp).path("data").path("filePath").asText();
        Path localMd = storageConfig.resolveSafePath(relPath);
        trackFileForCleanup(localMd);
        assertThat(Files.readString(localMd, StandardCharsets.UTF_8))
                .contains("修订后的架构评审纪要")
                .contains("全员确认采用双引擎策略架构。");

        // 导出 MD 格式
        MvcResult mdExport = mockMvc.perform(get("/api/minutes/{meetingId}/export", rec.getId())
                        .param("format", "md")
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(mdExport.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains(".md");
        assertThat(mdExport.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("# 修订后的架构评审纪要");

        // 导出 TXT 纯文本格式
        MvcResult txtExport = mockMvc.perform(get("/api/minutes/{meetingId}/export", rec.getId())
                        .param("format", "txt")
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(txtExport.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains(".txt");
        assertThat(txtExport.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("会议标题：修订后的架构评审纪要")
                .contains("【完整转录逐字稿】");
    }

    private Path createSampleWavFile(long seedId) throws Exception {
        byte[] webm = synthesizeWebmBytes(1, true);
        Path tempWebm = storageConfig.getTempDir().resolve("m5_src_" + seedId + ".webm");
        Files.write(tempWebm, webm);
        trackFileForCleanup(tempWebm);
        FFmpegService.ProcessedMedia media = ffmpegService.processUploadedRecording(tempWebm, seedId);
        trackFileForCleanup(media.getVideoAbsolutePath());
        trackFileForCleanup(media.getAudioAbsolutePath());
        return media.getAudioAbsolutePath();
    }

    private MeetingRecord createArchivedMeetingRecord(Long userId, String title) throws Exception {
        MeetingRecord rec = new MeetingRecord();
        rec.setUserId(userId);
        rec.setTitle(title);
        rec.setPlannedDurationSec(120);
        rec.setActualDurationSec(2);
        rec.setMeetingStatus(MeetingService.STATUS_COMPLETED);
        rec.setStartTime(LocalDateTime.now().minusMinutes(2));
        rec.setEndTime(LocalDateTime.now());
        meetingRecordMapper.insert(rec);

        byte[] webm = synthesizeWebmBytes(1, true);
        Path tempWebm = storageConfig.getTempDir().resolve("m5_rec_" + rec.getId() + ".webm");
        Files.write(tempWebm, webm);
        trackFileForCleanup(tempWebm);

        FFmpegService.ProcessedMedia media = ffmpegService.processUploadedRecording(tempWebm, rec.getId());
        trackFileForCleanup(media.getVideoAbsolutePath());
        trackFileForCleanup(media.getAudioAbsolutePath());

        rec.setVideoPath(media.getVideoRelativePath());
        rec.setAudioPath(media.getAudioRelativePath());
        meetingRecordMapper.updateById(rec);
        return rec;
    }

}
