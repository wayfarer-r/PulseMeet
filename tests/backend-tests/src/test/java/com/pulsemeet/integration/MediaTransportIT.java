package com.pulsemeet.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 慢速专项，显式执行 mvn -Dtest=MediaTransportIT test。
 * 通过随机端口验证容器实际处理 multipart 的结果，另以本地 HTTP 服务触发真实读取超时。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
class MediaTransportIT extends BaseIntegrationTestSupport {
    @LocalServerPort
    private int port;
    private String token;
    private long meetingId;
    private String originalUrl;

    @BeforeEach
    void createMeeting() throws Exception {
        originalUrl = meetingProperties.getWhisper().getApi().getBaseUrl();
        var user = registerTestUser("media_it", "Pulse123", "媒体专项", "13800138001");
        String login = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("username", user.getUsername(), "password", "Pulse123"))))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(UTF_8);
        token = parseResultJson(login).at("/data/token").asText();
        String started = mockMvc.perform(post("/api/meetings/start").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"媒体上传与转录专项","plannedDurationSec":60}
                                """))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(UTF_8);
        meetingId = parseResultJson(started).at("/data/id").asLong();
    }

    @AfterEach
    void restoreConfigurationAndCollectOutputs() {
        meetingProperties.getWhisper().getApi().setApiKey("");
        meetingProperties.getWhisper().getApi().setBaseUrl(originalUrl);
        MeetingRecord record = meetingRecordMapper.selectById(meetingId);
        if (record != null) {
            if (record.getVideoPath() != null) trackFileForCleanup(storageConfig.resolveSafePath(record.getVideoPath()));
            if (record.getAudioPath() != null) trackFileForCleanup(storageConfig.resolveSafePath(record.getAudioPath()));
        }
    }

    @ParameterizedTest(name = "M3-TC-08 / ADV-09 上传 {0} MiB 应收到 HTTP {1}")
    @CsvSource({"480,200", "520,413"})
    void multipartUploadLimit(int sizeMiB, int expectedStatus) throws Exception {
        HttpResponse<String> response;
        try {
            response = upload(sizeMiB);
        } catch (IOException ex) {
            throw new AssertionError(sizeMiB + " MiB 上传应收到完整 HTTP " + expectedStatus
                    + " 响应，实际传输中断：" + ex.getMessage(), ex);
        }
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        JsonNode result = parseResultJson(response.body());
        assertThat(result.path("code").asInt()).isEqualTo(expectedStatus);
        MeetingRecord record = meetingRecordMapper.selectById(meetingId);
        if (expectedStatus == 413) {
            assertThat(result.path("message").asText()).contains("500MB");
            assertThat(record.getMeetingStatus()).isZero();
            assertThat(record.getVideoPath()).isNull();
            assertThat(record.getAudioPath()).isNull();
        } else {
            assertThat(record.getMeetingStatus()).isEqualTo(2);
            assertThat(storageConfig.resolveSafePath(record.getVideoPath())).isNotEmptyFile();
            assertThat(storageConfig.resolveSafePath(record.getAudioPath())).isNotEmptyFile();
            // 未配置外部 AI，等待异步转录终止后再删除测试数据。
            awaitMinutesStatus(meetingId, 3, 10_000);
        }
    }

    @Test
    @DisplayName("ADV-16 / M5-TC-04 Whisper 读取超时后通过重转接口恢复，完成时清空错误信息")
    void readTimeoutThenRetry() throws Exception {
        var api = meetingProperties.getWhisper().getApi();
        long timeoutMs = Math.max(30, api.getTimeoutSeconds()) * 1000L;
        api.setBaseUrl(startMockOpenAiServer(200, "{}", timeoutMs + 5000, 200, "{}"));
        api.setApiKey("test-only");
        assertThat(upload(0).statusCode()).isEqualTo(200);
        MeetingMinutes failed = awaitMinutesStatus(meetingId, 3, timeoutMs + 15_000);
        assertThat(failed.getErrorMsg()).containsIgnoringCase("timed out");
        assertThat(meetingRecordMapper.selectById(meetingId).getMeetingStatus()).isEqualTo(2);

        api.setBaseUrl(startMockOpenAiServer(200, "{\"text\":\"超时后重转成功。\"}", 0, 200, "{}"));
        mockMvc.perform(post("/api/minutes/{meetingId}/retranscribe", meetingId).header("token", token))
                .andExpect(jsonPath("$.code").value(200));
        MeetingMinutes done = awaitMinutesStatus(meetingId, 2, 10_000);
        Path markdown = storageConfig.resolveSafePath(done.getFilePath());
        trackFileForCleanup(markdown);
        assertThat(done.getId()).isEqualTo(failed.getId());
        assertThat(done.getContent()).contains("超时后重转成功");
        assertThat(Files.readString(markdown)).contains("超时后重转成功");
        assertThat(done.getErrorMsg()).as("完成后不应保留上次失败原因").isNull();
    }

    private HttpResponse<String> upload(int sizeMiB) throws Exception {
        Path file = Files.createTempFile(storageConfig.getTempDir(), "media-it-", ".webm");
        trackFileForCleanup(file);
        Files.write(file, synthesizeWebmBytes(1, true));
        if (sizeMiB > 0) {
            // WebM 末尾追加 EBML Void 填充，保留原音视频。请求流式读取文件，避免在 JVM 中分配 500 MiB 数组。
            try (RandomAccessFile out = new RandomAccessFile(file.toFile(), "rw")) {
                int size = sizeMiB * 1024 * 1024;
                out.seek(out.length());
                out.writeByte(0xec);
                out.writeByte(0x08); // 5 字节 VINT
                out.writeInt(size - (int) out.getFilePointer() - 4);
                out.setLength(size);
            }
        }
        String boundary = "PulseMeetTestBoundary";
        // 服务器提前断开时也关闭流，Windows 上才能立即删除大文件。
        try (var stream = Files.newInputStream(file)) {
            var body = BodyPublishers.concat(
                    BodyPublishers.ofString("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; "
                            + "filename=\"test.webm\"\r\nContent-Type: video/webm\r\n\r\n"),
                    BodyPublishers.fromPublisher(BodyPublishers.ofInputStream(() -> stream), Files.size(file)),
                    BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
            URI url = URI.create("http://127.0.0.1:" + port + "/api/meetings/" + meetingId + "/upload");
            var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(90))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("token", token).POST(body).build();
            return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
                    .send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
        }
    }
}
