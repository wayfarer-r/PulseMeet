package com.pulsemeet.controller;

import com.pulsemeet.common.ProcessExecutor;
import com.pulsemeet.common.Result;
import com.pulsemeet.config.MeetingProperties;
import com.pulsemeet.config.StorageConfig;
import com.pulsemeet.mapper.SysUserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统健康检查与运行环境探针接口
 */
@Tag(name = "系统健康检查", description = "验证服务状态、MySQL 连通性、FFmpeg 可用性与本地存储目录")
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SystemHealthController {

    private final SysUserMapper sysUserMapper;
    private final StorageConfig storageConfig;
    private final MeetingProperties meetingProperties;
    private final ProcessExecutor processExecutor;

    @Operation(summary = "系统健康与引擎环境检测")
    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("service", "PulseMeet AI Backend");
        info.put("status", "UP");

        // 检查数据库连接
        boolean dbOk = false;
        long userCount = 0;
        try {
            userCount = sysUserMapper.selectCount(null);
            dbOk = true;
        } catch (Exception ignored) {
            dbOk = false;
        }
        info.put("databaseConnected", dbOk);
        info.put("registeredUsers", userCount);

        // 检查本地存储目录
        info.put("storageRoot", storageConfig.getRootPath().toString());
        info.put("storageReady", Files.isDirectory(storageConfig.getVideosDir())
                && Files.isDirectory(storageConfig.getAudiosDir())
                && Files.isDirectory(storageConfig.getMinutesDir()));

        // 检查 FFmpeg 可用性
        boolean ffmpegAvailable = false;
        String ffmpegVersion = "未检测到";
        try {
            ProcessExecutor.ExecutionResult res = processExecutor.execute(
                    List.of(meetingProperties.getFfmpeg().getPath(), "-version"), 5);
            if (res.isSuccess() && res.getStdout() != null) {
                ffmpegAvailable = true;
                String[] lines = res.getStdout().split("\\r?\\n");
                ffmpegVersion = lines.length > 0 ? lines[0].trim() : "available";
            }
        } catch (Exception ignored) {
            ffmpegAvailable = false;
        }
        info.put("ffmpegAvailable", ffmpegAvailable);
        info.put("ffmpegVersion", ffmpegVersion);

        // Whisper & LLM 配置状态
        info.put("whisperMode", meetingProperties.getWhisper().getMode());
        info.put("llmEnhanced", meetingProperties.getLlm().isEnabled()
                && !meetingProperties.getLlm().getApiKey().isBlank());

        return Result.ok(info);
    }
}
