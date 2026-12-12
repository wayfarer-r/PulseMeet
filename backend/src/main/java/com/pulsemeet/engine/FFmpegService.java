package com.pulsemeet.engine;

import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.common.ProcessExecutor;
import com.pulsemeet.config.MeetingProperties;
import com.pulsemeet.config.StorageConfig;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * FFmpeg 音视频处理引擎
 * <p>
 * 负责将前端上传的 WebM 录制流：
 * 1. 转码封装为浏览器全兼容的标准 H.264/AAC MP4（开启 faststart 以支持 Range 拖动回放）；
 * 2. 抽离 16kHz 单声道 16-bit PCM WAV 音频文件供 Whisper 语音转写。
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FFmpegService {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final ProcessExecutor processExecutor;
    private final MeetingProperties meetingProperties;
    private final StorageConfig storageConfig;

    @Getter
    @AllArgsConstructor
    public static class ProcessedMedia {
        private final String videoRelativePath;
        private final String audioRelativePath;
        private final Path videoAbsolutePath;
        private final Path audioAbsolutePath;
    }

    /**
     * 一站式处理上传的临时录制文件，生成标准 MP4 与 16kHz 单声道 WAV
     */
    public ProcessedMedia processUploadedRecording(Path inputSource, Long meetingId) {
        if (inputSource == null || !Files.exists(inputSource)) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "待转码的录制临时文件不存在");
        }

        String stamp = LocalDateTime.now().format(FILE_TS);
        String baseName = "meeting_" + meetingId + "_" + stamp;
        Path targetMp4 = storageConfig.getVideosDir().resolve(baseName + ".mp4");
        Path targetWav = storageConfig.getAudiosDir().resolve(baseName + ".wav");

        transcodeToMp4(inputSource, targetMp4);
        extractWhisperWav(targetMp4, targetWav);

        return new ProcessedMedia(
                storageConfig.toRelativePath(targetMp4),
                storageConfig.toRelativePath(targetWav),
                targetMp4,
                targetWav
        );
    }

    /**
     * 封装标准 MP4（H.264 + AAC + moov 前置 faststart）
     */
    public void transcodeToMp4(Path inputFile, Path outputMp4) {
        String ffmpeg = meetingProperties.getFfmpeg().getPath();
        long timeout = meetingProperties.getFfmpeg().getTimeoutSeconds();

        List<String> command = List.of(
                ffmpeg,
                "-y",
                "-i", inputFile.toAbsolutePath().toString(),
                "-c:v", "libx264",
                "-preset", "veryfast",
                "-crf", "23",
                "-pix_fmt", "yuv420p",
                "-c:a", "aac",
                "-b:a", "128k",
                "-movflags", "+faststart",
                outputMp4.toAbsolutePath().toString()
        );

        ProcessExecutor.ExecutionResult result = processExecutor.execute(command, null, timeout, null);
        if (!result.isSuccess() || !Files.exists(outputMp4) || fileSizeSafe(outputMp4) <= 0) {
            log.error("FFmpeg 转码 MP4 失败 (exit={}, timedOut={}): {}",
                    result.getExitCode(), result.isTimedOut(), result.getStderr());
            throw new BusinessException(ErrorCode.MEDIA_PROCESS_ERROR,
                    result.isTimedOut() ? "视频转码超时，请缩短单次录制时长后重试" : "FFmpeg 封装 MP4 失败，请检查录制流或本机 FFmpeg 配置");
        }
        log.info("FFmpeg 封装 MP4 完成: {} ({} bytes)", outputMp4.getFileName(), fileSizeSafe(outputMp4));
    }

    /**
     * 抽离 16kHz 单声道 16-bit PCM WAV 音频（适配 Whisper 标准输入）
     */
    public void extractWhisperWav(Path sourceMedia, Path outputWav) {
        String ffmpeg = meetingProperties.getFfmpeg().getPath();
        long timeout = meetingProperties.getFfmpeg().getTimeoutSeconds();

        List<String> command = List.of(
                ffmpeg,
                "-y",
                "-i", sourceMedia.toAbsolutePath().toString(),
                "-vn",
                "-acodec", "pcm_s16le",
                "-ar", "16000",
                "-ac", "1",
                outputWav.toAbsolutePath().toString()
        );

        ProcessExecutor.ExecutionResult result = processExecutor.execute(command, null, timeout, null);
        if (!result.isSuccess() || !Files.exists(outputWav) || fileSizeSafe(outputWav) <= 44) {
            log.warn("源视频可能缺少音轨，尝试生成兜底静音 16kHz WAV。stderr={}", result.getStderr());
            generateFallbackSilentWav(outputWav);
        } else {
            log.info("FFmpeg 抽离 16kHz 单声道 WAV 完成: {} ({} bytes)", outputWav.getFileName(), fileSizeSafe(outputWav));
        }
    }

    private void generateFallbackSilentWav(Path outputWav) {
        String ffmpeg = meetingProperties.getFfmpeg().getPath();
        List<String> fallbackCmd = List.of(
                ffmpeg,
                "-y",
                "-f", "lavfi",
                "-i", "anullsrc=r=16000:cl=mono",
                "-t", "1",
                "-acodec", "pcm_s16le",
                outputWav.toAbsolutePath().toString()
        );
        ProcessExecutor.ExecutionResult fallbackRes = processExecutor.execute(fallbackCmd, 30);
        if (!fallbackRes.isSuccess() || !Files.exists(outputWav)) {
            throw new BusinessException(ErrorCode.MEDIA_PROCESS_ERROR, "抽离会议音频 WAV 失败");
        }
    }

    private long fileSizeSafe(Path path) {
        try {
            return Files.size(path);
        } catch (IOException ex) {
            return -1L;
        }
    }
}
