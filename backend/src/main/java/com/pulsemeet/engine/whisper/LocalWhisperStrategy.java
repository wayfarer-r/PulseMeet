package com.pulsemeet.engine.whisper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.common.ProcessExecutor;
import com.pulsemeet.config.MeetingProperties;
import com.pulsemeet.config.StorageConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Whisper 策略实现 B（离线兜底模式）：调用本地 whisper.cpp (whisper-cli / main)
 * <p>
 * 保障断网答辩环境下 100% 可用：
 * - 通过 ProcessExecutor 防死锁执行本地命令并输出 JSON；
 * - 兼容解析 whisper.cpp 原生 JSON（transcription[].offsets）及标准 segments JSON。
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocalWhisperStrategy implements TranscriptionService {

    private final MeetingProperties meetingProperties;
    private final StorageConfig storageConfig;
    private final ProcessExecutor processExecutor;
    private final ObjectMapper objectMapper;

    @Override
    public String getMode() {
        return "local";
    }

    @Override
    public TranscriptionResult transcribe(Path wavAudioPath, Consumer<Integer> progressCallback) {
        if (wavAudioPath == null || !Files.exists(wavAudioPath)) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "待转录的 WAV 音频文件不存在");
        }

        MeetingProperties.Whisper.Local localCfg = meetingProperties.getWhisper().getLocal();
        Path modelFile = Paths.get(localCfg.getModelPath());
        if (!Files.exists(modelFile)) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "本地 Whisper 模型文件不存在: " + modelFile.toAbsolutePath()
                            + "（请下载 ggml-base.bin 至该路径，或切回 meeting.whisper.mode=api）");
        }

        String prefixName = "whisper_" + UUID.randomUUID().toString().replace("-", "");
        Path outputPrefix = storageConfig.getTempDir().resolve(prefixName);
        Path expectedJson = storageConfig.getTempDir().resolve(prefixName + ".json");

        try {
            if (progressCallback != null) {
                progressCallback.accept(45);
            }

            List<String> command = List.of(
                    localCfg.getCommand(),
                    "-m", modelFile.toAbsolutePath().toString(),
                    "-f", wavAudioPath.toAbsolutePath().toString(),
                    "-l", localCfg.getLanguage(),
                    "-oj",
                    "-of", outputPrefix.toAbsolutePath().toString()
            );

            ProcessExecutor.ExecutionResult result = processExecutor.execute(
                    command, null, localCfg.getTimeoutSeconds(), line -> {
                        if (line.contains("progress") && progressCallback != null) {
                            progressCallback.accept(65);
                        }
                    }
            );

            if (!result.isSuccess()) {
                log.error("本地 whisper.cpp 转录失败 (exit={}, timedOut={}): {}",
                        result.getExitCode(), result.isTimedOut(), result.getStderr());
                throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                        result.isTimedOut()
                                ? "本地 Whisper 推理超时，建议换用更轻量的 tiny/base 模型"
                                : "本地 Whisper 执行失败，请确认 whisper-cli 已加入 PATH 或检查配置路径");
            }

            if (!Files.exists(expectedJson)) {
                throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                        "本地 Whisper 执行结束但未生成输出 JSON: " + expectedJson.getFileName());
            }

            if (progressCallback != null) {
                progressCallback.accept(80);
            }

            String jsonContent = Files.readString(expectedJson, StandardCharsets.UTF_8);
            return parseWhisperCppJson(jsonContent, localCfg.getLanguage());
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR, "读取本地 Whisper 输出文件失败: " + ex.getMessage());
        } finally {
            try {
                Files.deleteIfExists(expectedJson);
            } catch (IOException ignored) {
            }
        }
    }

    /**
     * 解析 whisper.cpp (-oj) 或兼容格式 JSON
     */
    public TranscriptionResult parseWhisperCppJson(String jsonContent, String defaultLanguage) {
        try {
            JsonNode root = objectMapper.readTree(jsonContent);
            List<TranscriptSegment> segments = new ArrayList<>();
            StringBuilder fullTextBuilder = new StringBuilder();

            JsonNode transcriptionNode = root.path("transcription");
            if (transcriptionNode.isArray() && !transcriptionNode.isEmpty()) {
                int idx = 0;
                for (JsonNode item : transcriptionNode) {
                    String text = item.path("text").asText("").trim();
                    if (text.isEmpty()) continue;
                    double fromMs = item.path("offsets").path("from").asDouble(0.0);
                    double toMs = item.path("offsets").path("to").asDouble(fromMs + 2000.0);
                    double startSec = roundTwoDecimals(fromMs / 1000.0);
                    double endSec = roundTwoDecimals(Math.max(startSec, toMs / 1000.0));
                    segments.add(TranscriptSegment.builder()
                            .id(idx++)
                            .startSec(startSec)
                            .endSec(endSec)
                            .text(text)
                            .build());
                    if (!fullTextBuilder.isEmpty()) {
                        fullTextBuilder.append('\n');
                    }
                    fullTextBuilder.append(text);
                }
            } else if (root.path("segments").isArray()) {
                int idx = 0;
                for (JsonNode item : root.path("segments")) {
                    String text = item.path("text").asText("").trim();
                    if (text.isEmpty()) continue;
                    double startSec = roundTwoDecimals(item.path("start").asDouble(0.0));
                    double endSec = roundTwoDecimals(Math.max(startSec, item.path("end").asDouble(startSec + 2.0)));
                    segments.add(TranscriptSegment.builder()
                            .id(idx++)
                            .startSec(startSec)
                            .endSec(endSec)
                            .text(text)
                            .build());
                    if (!fullTextBuilder.isEmpty()) {
                        fullTextBuilder.append('\n');
                    }
                    fullTextBuilder.append(text);
                }
            }

            String fullText = fullTextBuilder.toString().trim();
            if (fullText.isEmpty() && root.has("text")) {
                fullText = root.path("text").asText("").trim();
            }

            return TranscriptionResult.builder()
                    .fullText(fullText)
                    .language(defaultLanguage != null ? defaultLanguage : "zh")
                    .engineUsed("whisper-local")
                    .segments(segments)
                    .build();
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR, "解析本地 Whisper JSON 失败: " + ex.getMessage());
        }
    }

    private double roundTwoDecimals(double val) {
        return Math.round(val * 100.0) / 100.0;
    }
}
