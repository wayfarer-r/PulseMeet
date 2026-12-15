package com.pulsemeet.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.service.MeetingService;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("M3 会议模块（录制参数、FFmpeg MP4/WAV 归档、HTTP 206 Range 与防越权）专项测试")
class M3MeetingModuleTest extends BaseIntegrationTestSupport {

    @Test
    @DisplayName("M3-TC-01: 发起会议标题长度边界（2~120字）与最短倒计时（≥10秒）参数校验")
    void m3Tc01_startMeetingBoundaryValidation() throws Exception {
        LoginVO login = registerAndLoginTestUser("m3_tc01");

        // 标题 1 字、121 字、时长 9 秒均被拦截
        Object[][] invalidPayloads = {
                {"会", 60},
                {"题".repeat(121), 60},
                {"合法会议标题", 9}
        };
        for (Object[] bad : invalidPayloads) {
            mockMvc.perform(post("/api/meetings/start")
                            .header("token", login.getToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "title", bad[0],
                                    "plannedDurationSec", bad[1]
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));
        }

        // 边界内：2 个字标题 + 10 秒最小时长正常创建
        String okResp = mockMvc.perform(post("/api/meetings/start")
                        .header("token", login.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "晨会",
                                "plannedDurationSec", 10
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.meetingStatus").value(MeetingService.STATUS_ONGOING))
                .andExpect(jsonPath("$.data.plannedDurationSec").value(10))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        long meetingId = parseResultJson(okResp).path("data").path("id").asLong();
        MeetingRecord rec = meetingRecordMapper.selectById(meetingId);
        assertThat(rec.getMeetingStatus()).isEqualTo(MeetingService.STATUS_ONGOING);
        assertThat(rec.getStartTime()).isNotNull();
    }

    @Test
    @DisplayName("M3-TC-03 (后端静音兜底): 上传无音轨纯视频 WebM 时自动生成 16kHz 单声道静音 WAV")
    void m3Tc03_videoWithoutAudioTrackGeneratesFallbackSilentWav() throws Exception {
        LoginVO login = registerAndLoginTestUser("m3_tc03");
        long meetingId = startSampleMeeting(login.getToken(), "无麦克风静音测试会议", 60);

        byte[] silentWebm = synthesizeWebmBytes(1, false);
        MockMultipartFile filePart = new MockMultipartFile("file", "silent.webm", "video/webm", silentWebm);

        String resp = mockMvc.perform(multipart("/api/meetings/{id}/upload", meetingId)
                        .file(filePart)
                        .param("actualDurationSec", "1")
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hasVideo").value(true))
                .andExpect(jsonPath("$.data.hasAudio").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode data = parseResultJson(resp).path("data");
        Path mp4 = storageConfig.resolveSafePath(data.path("videoPath").asText());
        Path wav = storageConfig.resolveSafePath(data.path("audioPath").asText());
        trackFileForCleanup(mp4);
        trackFileForCleanup(wav);

        assertThat(Files.exists(mp4)).isTrue();
        assertThat(Files.exists(wav)).isTrue();
        assertWavHeaderMono16k(wav);
    }

    @Test
    @DisplayName("M3-TC-06 & M3-TC-09: FFmpeg 封装标准 MP4 + 抽离 16kHz WAV、HTTP 206 Range 分片播放、WAV 下载与文件丢失容错")
    void m3Tc06And09_uploadArchiveRangeStreamDownloadAndMissingFileError() throws Exception {
        LoginVO login = registerAndLoginTestUser("m3_tc06");
        long meetingId = startSampleMeeting(login.getToken(), "FFmpeg 归档与 Range 回放测试", 120);

        byte[] webmBytes = synthesizeWebmBytes(2, true);
        MockMultipartFile filePart = new MockMultipartFile("file", "meeting.webm", "video/webm", webmBytes);

        String uploadResp = mockMvc.perform(multipart("/api/meetings/{id}/upload", meetingId)
                        .file(filePart)
                        .param("actualDurationSec", "2")
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.meetingStatus").value(MeetingService.STATUS_COMPLETED))
                .andExpect(jsonPath("$.data.actualDurationSec").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode data = parseResultJson(uploadResp).path("data");
        Path mp4Path = storageConfig.resolveSafePath(data.path("videoPath").asText());
        Path wavPath = storageConfig.resolveSafePath(data.path("audioPath").asText());
        trackFileForCleanup(mp4Path);
        trackFileForCleanup(wavPath);

        assertThat(Files.exists(mp4Path)).isTrue();
        assertThat(Files.size(mp4Path)).isGreaterThan(1000L);
        // 检查生成文件本身，避免仅凭扩展名或 FFmpeg 参数判定编码。
        var probe = processExecutor.execute(List.of(
                System.getenv().getOrDefault("FFPROBE_PATH", "ffprobe"),
                "-v", "error", "-show_entries", "stream=codec_name,pix_fmt", "-of", "json",
                mp4Path.toString()), 15);
        assertThat(probe.isSuccess()).as(probe.getStderr()).isTrue();
        JsonNode streams = objectMapper.readTree(probe.getStdout()).get("streams");
        assertThat(streams.findValuesAsText("codec_name")).contains("h264", "aac");
        assertThat(streams.findValuesAsText("pix_fmt")).contains("yuv420p");
        String mp4 = Files.readString(mp4Path, StandardCharsets.ISO_8859_1);
        assertThat(mp4.indexOf("moov")).as("faststart 索引应位于媒体数据前")
                .isPositive().isLessThan(mp4.indexOf("mdat"));
        assertWavHeaderMono16k(wavPath);

        // 临时上传文件已被清理
        try (var tempStream = Files.list(storageConfig.getTempDir())) {
            boolean leftoverUpload = tempStream.anyMatch(p -> p.getFileName().toString().startsWith("upload_" + meetingId + "_"));
            assertThat(leftoverUpload).isFalse();
        }

        // M3-TC-09: HTTP 206 Partial Content 分片请求
        MvcResult rangeRes = mockMvc.perform(get("/api/meetings/{id}/video", meetingId)
                        .header("token", login.getToken())
                        .header(HttpHeaders.RANGE, "bytes=0-511"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
                .andReturn();
        assertThat(rangeRes.getResponse().getContentAsByteArray()).hasSize(512);
        assertThat(rangeRes.getResponse().getHeader(HttpHeaders.CONTENT_RANGE))
                .isEqualTo("bytes 0-511/" + Files.size(mp4Path));
        assertThat(rangeRes.getResponse().getContentAsByteArray())
                .isEqualTo(java.util.Arrays.copyOf(Files.readAllBytes(mp4Path), 512));

        // WAV 下载
        MvcResult wavRes = mockMvc.perform(get("/api/meetings/{id}/audio", meetingId)
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(wavRes.getResponse().getContentType()).startsWith("audio/wav");
        assertThat(wavRes.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment");
        assertThat(wavRes.getResponse().getContentAsByteArray().length).isGreaterThan(1000);

        // 模拟本地磁盘媒体文件丢失 -> 返回 code=2003
        Files.deleteIfExists(mp4Path);
        mockMvc.perform(get("/api/meetings/{id}/video", meetingId)
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.MEDIA_FILE_MISSING.getCode()));
    }

    @Test
    @DisplayName("M3-TC-08: 空文件、损坏媒体流上传容错与会议取消状态回滚")
    void m3Tc08_emptyFileCorruptStreamAndCancelHandling() throws Exception {
        LoginVO login = registerAndLoginTestUser("m3_tc08");

        // 1. 空文件 -> code=400
        long mEmpty = startSampleMeeting(login.getToken(), "空文件测试", 60);
        MockMultipartFile emptyPart = new MockMultipartFile("file", "empty.webm", "video/webm", new byte[0]);
        mockMvc.perform(multipart("/api/meetings/{id}/upload", mEmpty)
                        .file(emptyPart)
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));

        // 2. 伪造乱码非视频流 -> FFmpeg 失败返回 code=2004 且状态置为 3（异常）
        long mCorrupt = startSampleMeeting(login.getToken(), "损坏流测试", 60);
        MockMultipartFile corruptPart = new MockMultipartFile(
                "file", "corrupt.webm", "video/webm", "NOT_A_VALID_WEBM_BINARY_DATA".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/meetings/{id}/upload", mCorrupt)
                        .file(corruptPart)
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.MEDIA_PROCESS_ERROR.getCode()));
        assertThat(meetingRecordMapper.selectById(mCorrupt).getMeetingStatus()).isEqualTo(MeetingService.STATUS_FAILED);

        // 3. 取消进行中会议 -> 状态置为 3 且记录 end_time
        long mCancel = startSampleMeeting(login.getToken(), "取消会议测试", 60);
        mockMvc.perform(post("/api/meetings/{id}/cancel", mCancel)
                        .header("token", login.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        MeetingRecord cancelled = meetingRecordMapper.selectById(mCancel);
        assertThat(cancelled.getMeetingStatus()).isEqualTo(MeetingService.STATUS_FAILED);
        assertThat(cancelled.getEndTime()).isNotNull();
    }

    @Test
    @DisplayName("M3-TC-10: 跨用户横向越权 403 拦截、目录穿越拦截与删除会议物理清理")
    void m3Tc10_crossUserForbiddenPathTraversalAndDeleteCleanup() throws Exception {
        LoginVO userA = registerAndLoginTestUser("m3_userA");
        LoginVO userB = registerAndLoginTestUser("m3_userB");

        long meetingA = startSampleMeeting(userA.getToken(), "用户A私有会议", 60);
        MockMultipartFile filePart = new MockMultipartFile("file", "a.webm", "video/webm", synthesizeWebmBytes(1, true));
        String upResp = mockMvc.perform(multipart("/api/meetings/{id}/upload", meetingA)
                        .file(filePart)
                        .header("token", userA.getToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode data = parseResultJson(upResp).path("data");
        Path mp4 = storageConfig.resolveSafePath(data.path("videoPath").asText());
        Path wav = storageConfig.resolveSafePath(data.path("audioPath").asText());
        trackFileForCleanup(mp4);
        trackFileForCleanup(wav);

        // 用户 B 尝试查看、播放、下载、取消、删除用户 A 的会议 -> 全部返回 code=403
        mockMvc.perform(get("/api/meetings/{id}", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/meetings/{id}/video", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/meetings/{id}/audio", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(post("/api/meetings/{id}/cancel", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        mockMvc.perform(delete("/api/meetings/{id}", meetingA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));

        // 防目录穿越校验
        assertThatThrownBy(() -> storageConfig.resolveSafePath("../../Windows/win.ini"))
                .isInstanceOf(SecurityException.class);

        // 用户 A 正常删除 -> 数据库记录与磁盘物理文件同步清理
        mockMvc.perform(delete("/api/meetings/{id}", meetingA).header("token", userA.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertThat(meetingRecordMapper.selectById(meetingA)).isNull();
        assertThat(Files.exists(mp4)).isFalse();
        assertThat(Files.exists(wav)).isFalse();
    }

    private long startSampleMeeting(String token, String title, int durationSec) throws Exception {
        String resp = mockMvc.perform(post("/api/meetings/start")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", title,
                                "plannedDurationSec", durationSec
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return parseResultJson(resp).path("data").path("id").asLong();
    }

    private void assertWavHeaderMono16k(Path wavFile) throws Exception {
        byte[] header = Files.readAllBytes(wavFile);
        assertThat(header.length).isGreaterThan(44);
        assertThat(new String(header, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(new String(header, 8, 4, StandardCharsets.US_ASCII)).isEqualTo("WAVE");
        short channels = ByteBuffer.wrap(header, 22, 2).order(ByteOrder.LITTLE_ENDIAN).getShort();
        int sampleRate = ByteBuffer.wrap(header, 24, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        short bits = ByteBuffer.wrap(header, 34, 2).order(ByteOrder.LITTLE_ENDIAN).getShort();
        assertThat(channels).isEqualTo((short) 1);
        assertThat(sampleRate).isEqualTo(16000);
        assertThat(bits).isEqualTo((short) 16);
    }
}
