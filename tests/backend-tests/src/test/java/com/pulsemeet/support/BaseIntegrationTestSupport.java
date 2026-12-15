package com.pulsemeet.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsemeet.common.ProcessExecutor;
import com.pulsemeet.config.MeetingProperties;
import com.pulsemeet.config.StorageConfig;
import com.pulsemeet.dto.LoginRequest;
import com.pulsemeet.dto.RegisterRequest;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.mapper.MeetingMinutesMapper;
import com.pulsemeet.mapper.MeetingRecordMapper;
import com.pulsemeet.mapper.MemberRechargeLogMapper;
import com.pulsemeet.mapper.SysUserMapper;
import com.pulsemeet.service.AuthService;
import com.pulsemeet.vo.LoginVO;
import com.pulsemeet.vo.UserProfileVO;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;

/**
 * 后端自动化测试公共基座（仅位于 tests/backend-tests，业务代码零感知）：
 * - 自动跟踪并在每个测试后级联清理创建的测试账号及关联表记录；
 * - 提供 FFmpeg 合成真实测试 WebM（含音频或纯画面无音轨）工具方法；
 * - 提供进程内轻量随机端口 HttpServer 模拟 OpenAI Whisper / LLM 云端接口。
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class BaseIntegrationTestSupport {

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected ObjectMapper objectMapper;
    @Autowired
    protected AuthService authService;
    @Autowired
    protected SysUserMapper sysUserMapper;
    @Autowired
    protected MemberRechargeLogMapper rechargeLogMapper;
    @Autowired
    protected MeetingRecordMapper meetingRecordMapper;
    @Autowired
    protected MeetingMinutesMapper meetingMinutesMapper;
    @Autowired
    protected StorageConfig storageConfig;
    @Autowired
    protected MeetingProperties meetingProperties;
    @Autowired
    protected ProcessExecutor processExecutor;

    private final List<Long> trackedUserIds = new ArrayList<>();
    private final List<Path> trackedFiles = new ArrayList<>();
    private HttpServer mockAiServer;
    private CountDownLatch whisperStarted;
    private CountDownLatch whisperRelease;

    protected String uniqueUsername(String prefix) {
        String cleanPrefix = prefix == null ? "qa" : prefix.replaceAll("[^a-zA-Z0-9_]", "");
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return (cleanPrefix + "_" + suffix).substring(0, Math.min(30, cleanPrefix.length() + 11));
    }

    protected void trackUserForCleanup(Long userId) {
        if (userId != null) {
            trackedUserIds.add(userId);
        }
    }

    protected void trackFileForCleanup(Path file) {
        if (file != null) {
            trackedFiles.add(file);
        }
    }

    protected UserProfileVO registerTestUser(String prefix, String password, String memberName, String contact) {
        RegisterRequest req = new RegisterRequest();
        req.setUsername(uniqueUsername(prefix));
        req.setPassword(password);
        req.setMemberName(memberName);
        req.setContact(contact);
        UserProfileVO profile = authService.register(req);
        trackUserForCleanup(profile.getId());
        return profile;
    }

    protected LoginVO registerAndLoginTestUser(String prefix) {
        String pwd = "Pulse123456";
        UserProfileVO user = registerTestUser(prefix, pwd, "测试员_" + prefix, "13800138000");
        LoginRequest loginReq = new LoginRequest();
        loginReq.setUsername(user.getUsername());
        loginReq.setPassword(pwd);
        return authService.login(loginReq);
    }

    protected JsonNode parseResultJson(String rawResponse) throws Exception {
        return objectMapper.readTree(rawResponse);
    }

    protected MeetingMinutes awaitMinutesStatus(Long meetingId, int targetStatus, long timeoutMs) {
        return await("会议 " + meetingId + " 转录状态应变为 " + targetStatus)
                .pollInterval(Duration.ofMillis(100))
                .atMost(Duration.ofMillis(timeoutMs))
                .until(() -> meetingMinutesMapper.selectOne(new LambdaQueryWrapper<MeetingMinutes>()
                                .eq(MeetingMinutes::getMeetingId, meetingId)),
                        m -> m != null && Integer.valueOf(targetStatus).equals(m.getTranscribeStatus()));
    }

    /**
     * 使用本机 FFmpeg 合成真实 WebM 录制流（支持含音轨或无音轨静音场景）
     */
    protected byte[] synthesizeWebmBytes(int durationSec, boolean withAudio) throws IOException {
        Path tempWebm = storageConfig.getTempDir().resolve("synth_" + UUID.randomUUID().toString().replace("-", "") + ".webm");
        trackFileForCleanup(tempWebm);
        List<String> cmd = new ArrayList<>();
        cmd.add(meetingProperties.getFfmpeg().getPath());
        cmd.add("-y");
        cmd.add("-f");
        cmd.add("lavfi");
        cmd.add("-i");
        cmd.add("testsrc=duration=" + durationSec + ":size=320x240:rate=15");
        if (withAudio) {
            cmd.add("-f");
            cmd.add("lavfi");
            cmd.add("-i");
            cmd.add("sine=frequency=440:duration=" + durationSec);
            cmd.add("-c:v");
            cmd.add("libvpx");
            cmd.add("-c:a");
            cmd.add("libopus");
        } else {
            cmd.add("-an");
            cmd.add("-c:v");
            cmd.add("libvpx");
        }
        cmd.add(tempWebm.toAbsolutePath().toString());

        ProcessExecutor.ExecutionResult res = processExecutor.execute(cmd, 30);
        if (!res.isSuccess() || !Files.exists(tempWebm)) {
            throw new IllegalStateException("FFmpeg 合成测试 WebM 失败: " + res.getStderr());
        }
        byte[] bytes = Files.readAllBytes(tempWebm);
        Files.deleteIfExists(tempWebm);
        return bytes;
    }

    /**
     * 启动进程内随机端口 Mock OpenAI 服务器（同时提供 /v1/audio/transcriptions 与 /v1/chat/completions）
     */
    protected String startMockOpenAiServer(int whisperStatus, String whisperBody, long whisperDelayMs,
                                           int llmStatus, String llmBody) throws IOException {
        stopMockOpenAiServer();
        whisperStarted = new CountDownLatch(1);
        whisperRelease = new CountDownLatch(1);
        mockAiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockAiServer.createContext("/v1/audio/transcriptions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            whisperStarted.countDown();
            if (whisperDelayMs > 0) {
                try {
                    whisperRelease.await(whisperDelayMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] payload = whisperBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(whisperStatus, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });
        mockAiServer.createContext("/v1/chat/completions", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            lastLlmRequestBody = new String(reqBytes, StandardCharsets.UTF_8);
            byte[] payload = llmBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(llmStatus, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });
        mockAiServer.start();
        int port = mockAiServer.getAddress().getPort();
        return "http://127.0.0.1:" + port + "/v1";
    }

    protected volatile String lastLlmRequestBody;

    protected void awaitWhisperRequest() throws InterruptedException {
        if (!whisperStarted.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("本地 Whisper 服务在 5 秒内未收到转录请求");
        }
    }

    protected void releaseWhisperResponse() {
        whisperRelease.countDown();
    }

    protected void stopMockOpenAiServer() {
        if (mockAiServer != null) {
            releaseWhisperResponse();
            mockAiServer.stop(0);
            mockAiServer = null;
        }
    }

    @AfterEach
    void baseTearDown() {
        stopMockOpenAiServer();
        for (Path p : trackedFiles) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
            }
        }
        trackedFiles.clear();

        for (Long uid : trackedUserIds) {
            try {
                sysUserMapper.deleteById(uid);
            } catch (Exception ignored) {
            }
        }
        trackedUserIds.clear();
    }
}
