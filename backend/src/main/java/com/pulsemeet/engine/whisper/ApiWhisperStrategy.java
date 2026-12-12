package com.pulsemeet.engine.whisper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.MeetingProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Whisper 策略实现 A（云端极速模式）：兼容 OpenAI /v1/audio/transcriptions 接口
 * 支持 verbose_json 返回带起止秒数的时间戳分段。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApiWhisperStrategy implements TranscriptionService {

    private final MeetingProperties meetingProperties;
    private final ObjectMapper objectMapper;

    @Override
    public String getMode() {
        return "api";
    }

    @Override
    public TranscriptionResult transcribe(Path wavAudioPath, Consumer<Integer> progressCallback) {
        if (wavAudioPath == null || !Files.exists(wavAudioPath)) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "待转录的 WAV 音频文件不存在");
        }

        MeetingProperties.Whisper.Api apiCfg = meetingProperties.getWhisper().getApi();
        if (apiCfg.getApiKey() == null || apiCfg.getApiKey().isBlank()) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "未配置 Whisper API Key：请在环境变量 WHISPER_API_KEY 或 application.yml 中配置，或将 meeting.whisper.mode 切换为 local 离线模式");
        }

        notifyProgress(progressCallback, 45);

        String endpoint = normalizeBaseUrl(apiCfg.getBaseUrl()) + "/audio/transcriptions";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(apiCfg.getApiKey().trim());

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new FileSystemResource(wavAudioPath));
        body.add("model", apiCfg.getModel());
        body.add("response_format", "verbose_json");
        if (apiCfg.getLanguage() != null && !apiCfg.getLanguage().isBlank()) {
            body.add("language", apiCfg.getLanguage());
        }
        body.add("timestamp_granularities[]", "segment");

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutMs = Math.max(30, apiCfg.getTimeoutSeconds()) * 1000;
        factory.setConnectTimeout(15_000);
        factory.setReadTimeout(timeoutMs);
        RestTemplate restTemplate = new RestTemplate(factory);

        try {
            log.info("调用云端 Whisper API: endpoint={}, model={}, file={}",
                    endpoint, apiCfg.getModel(), wavAudioPath.getFileName());
            notifyProgress(progressCallback, 60);
            ResponseEntity<String> response = restTemplate.postForEntity(
                    endpoint, new HttpEntity<>(body, headers), String.class
            );
            notifyProgress(progressCallback, 80);

            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                        "Whisper API 返回异常状态码: " + response.getStatusCode());
            }
            return parseVerboseJson(response.getBody(), apiCfg.getModel());
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            log.error("调用 Whisper API 通信失败", ex);
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "云端 Whisper API 请求失败，请检查网络、Base URL 或 Key 配置: " + ex.getMessage());
        }
    }

    /**
     * 解析 OpenAI 兼容 verbose_json 响应，提取完整文本与时间戳分段列表
     */
    public TranscriptionResult parseVerboseJson(String rawJson, String modelName) {
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            String fullText = root.path("text").asText("").trim();
            String language = root.path("language").asText("zh");

            List<TranscriptSegment> segments = new ArrayList<>();
            JsonNode segArray = root.path("segments");
            if (segArray.isArray() && !segArray.isEmpty()) {
                int idx = 0;
                for (JsonNode node : segArray) {
                    String text = node.path("text").asText("").trim();
                    if (text.isEmpty()) continue;
                    double start = node.path("start").asDouble(0.0);
                    double end = node.path("end").asDouble(start + 2.0);
                    segments.add(TranscriptSegment.builder()
                            .id(idx++)
                            .startSec(roundTwoDecimals(start))
                            .endSec(roundTwoDecimals(Math.max(start, end)))
                            .text(text)
                            .build());
                }
            }

            if (segments.isEmpty() && !fullText.isBlank()) {
                segments = buildFallbackSegments(fullText);
            }
            if (fullText.isBlank() && !segments.isEmpty()) {
                fullText = segments.stream().map(TranscriptSegment::getText).reduce((a, b) -> a + "\n" + b).orElse("");
            }

            return TranscriptionResult.builder()
                    .fullText(fullText)
                    .language(language)
                    .engineUsed("whisper-api:" + modelName)
                    .segments(segments)
                    .build();
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR, "解析 Whisper API 响应 JSON 失败: " + ex.getMessage());
        }
    }

    private List<TranscriptSegment> buildFallbackSegments(String fullText) {
        String[] sentences = fullText.split("(?<=[。！？.!?\\n])\\s*");
        List<TranscriptSegment> result = new ArrayList<>();
        double cursor = 0.0;
        int idx = 0;
        for (String sentence : sentences) {
            String trimmed = sentence.trim();
            if (trimmed.isEmpty()) continue;
            double estDuration = Math.max(2.0, trimmed.length() * 0.25);
            result.add(TranscriptSegment.builder()
                    .id(idx++)
                    .startSec(roundTwoDecimals(cursor))
                    .endSec(roundTwoDecimals(cursor + estDuration))
                    .text(trimmed)
                    .build());
            cursor += estDuration;
        }
        return result;
    }

    private String normalizeBaseUrl(String baseUrl) {
        String trimmed = baseUrl == null ? "https://api.openai.com/v1" : baseUrl.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private double roundTwoDecimals(double val) {
        return Math.round(val * 100.0) / 100.0;
    }

    private void notifyProgress(Consumer<Integer> callback, int percent) {
        if (callback != null) {
            callback.accept(percent);
        }
    }
}
