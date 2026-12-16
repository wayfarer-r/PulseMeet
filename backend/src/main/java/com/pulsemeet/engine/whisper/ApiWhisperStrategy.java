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
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Whisper 策略实现 A（云端极速模式）：
 * 1. 支持标准 OpenAI /v1/audio/transcriptions Multipart 接口（verbose_json 分段时间戳）；
 * 2. 支持 OpenCode Zen 等网关的 /v1/chat/completions 多模态 input_audio 音频转写协议，输出同构 verbose_json 分段。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApiWhisperStrategy implements TranscriptionService {

    private static final String USER_AGENT = "PulseMeet-AI/1.0";
    private static final String DEFAULT_OPENCODE_AUDIO_MODEL = "qwen3.8-omni-flash";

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
                    "未配置 Whisper API Key：请在 application-local.yml、环境变量 WHISPER_API_KEY/OPENCODE_API_KEY 或 application.yml 中配置，或将 meeting.whisper.mode 切换为 local 离线模式");
        }

        notifyProgress(progressCallback, 45);

        String protocol = resolveProtocol(apiCfg);
        if ("chat-audio".equals(protocol)) {
            return transcribeViaMultimodalChat(wavAudioPath, apiCfg, progressCallback);
        }

        try {
            return transcribeViaAudioTranscriptions(wavAudioPath, apiCfg, progressCallback);
        } catch (HttpClientErrorException.NotFound | HttpClientErrorException.MethodNotAllowed ex) {
            if ("auto".equalsIgnoreCase(apiCfg.getProtocol())) {
                log.info("网关未开放 /audio/transcriptions ({}), 自动切换至 /chat/completions 多模态音频转写协议", ex.getStatusCode());
                return transcribeViaMultimodalChat(wavAudioPath, apiCfg, progressCallback);
            }
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "云端 Whisper API 端点不存在或不支持该请求方法: " + ex.getMessage());
        } catch (RestClientException ex) {
            log.error("调用 Whisper API 通信失败", ex);
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "云端 Whisper API 请求失败，请检查网络、Base URL 或 Key 配置: " + ex.getMessage());
        }
    }

    /**
     * 协议 1：标准 OpenAI /v1/audio/transcriptions Multipart 上传
     */
    private TranscriptionResult transcribeViaAudioTranscriptions(
            Path wavAudioPath,
            MeetingProperties.Whisper.Api apiCfg,
            Consumer<Integer> progressCallback
    ) {
        String endpoint = normalizeBaseUrl(apiCfg.getBaseUrl()) + "/audio/transcriptions";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(apiCfg.getApiKey().trim());
        headers.set(HttpHeaders.USER_AGENT, USER_AGENT);

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new FileSystemResource(wavAudioPath));
        body.add("model", apiCfg.getModel());
        body.add("response_format", "verbose_json");
        if (apiCfg.getLanguage() != null && !apiCfg.getLanguage().isBlank()) {
            body.add("language", apiCfg.getLanguage());
        }
        body.add("timestamp_granularities[]", "segment");

        RestTemplate restTemplate = buildRestTemplate(apiCfg.getTimeoutSeconds());
        log.info("调用云端 Whisper transcriptions 接口: endpoint={}, model={}, file={}",
                endpoint, apiCfg.getModel(), wavAudioPath.getFileName());
        notifyProgress(progressCallback, 60);

        ResponseEntity<byte[]> response = restTemplate.postForEntity(
                endpoint, new HttpEntity<>(body, headers), byte[].class
        );
        notifyProgress(progressCallback, 80);

        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "Whisper API 返回异常状态码: " + response.getStatusCode());
        }
        String utf8Body = new String(response.getBody(), StandardCharsets.UTF_8);
        return parseVerboseJson(utf8Body, apiCfg.getModel());
    }

    /**
     * 协议 2：OpenCode Zen / OpenAI 兼容 /v1/chat/completions 多模态 input_audio 音频转写
     */
    private TranscriptionResult transcribeViaMultimodalChat(
            Path wavAudioPath,
            MeetingProperties.Whisper.Api apiCfg,
            Consumer<Integer> progressCallback
    ) {
        byte[] wavBytes;
        try {
            wavBytes = Files.readAllBytes(wavAudioPath);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "读取待转录 WAV 音频失败: " + ex.getMessage());
        }

        String base64Wav = Base64.getEncoder().encodeToString(wavBytes);
        String primaryModel = resolveAudioCapableModel(apiCfg.getModel(), apiCfg.getBaseUrl());
        String fallbackModel = apiCfg.getFallbackModel() != null ? apiCfg.getFallbackModel().trim() : "";

        try {
            return invokeMultimodalChatModel(primaryModel, base64Wav, wavAudioPath.getFileName().toString(), apiCfg, progressCallback);
        } catch (Exception primaryEx) {
            if (!fallbackModel.isEmpty() && !fallbackModel.equalsIgnoreCase(primaryModel)) {
                log.warn("主音频转写模型 [{}] 调用异常 ({})，自动尝试备用多模态模型 [{}]",
                        primaryModel, primaryEx.getMessage(), fallbackModel);
                try {
                    return invokeMultimodalChatModel(fallbackModel, base64Wav, wavAudioPath.getFileName().toString(), apiCfg, progressCallback);
                } catch (BusinessException fbBizEx) {
                    throw fbBizEx;
                } catch (Exception fbEx) {
                    throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                            "云端多模态音频转写失败: " + fbEx.getMessage());
                }
            }
            if (primaryEx instanceof BusinessException bizEx) {
                throw bizEx;
            }
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "云端多模态音频转写失败，请检查网络、Base URL 或 API Key: " + primaryEx.getMessage());
        }
    }

    private TranscriptionResult invokeMultimodalChatModel(
            String audioModel,
            String base64Wav,
            String fileName,
            MeetingProperties.Whisper.Api apiCfg,
            Consumer<Integer> progressCallback
    ) throws IOException {
        String endpoint = normalizeBaseUrl(apiCfg.getBaseUrl()) + "/chat/completions";
        String lang = (apiCfg.getLanguage() == null || apiCfg.getLanguage().isBlank()) ? "zh" : apiCfg.getLanguage().trim();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", audioModel);
        payload.put("temperature", 0.1);
        payload.put("messages", List.of(
                Map.of(
                        "role", "system",
                        "content", "你是专业的高精度语音转写引擎（输出兼容 Whisper verbose_json 格式）。请仔细听取音频，按自然语句停顿逐字转写，只输出严格合法的 JSON 对象（不要包含 Markdown 代码块），格式为：{\"language\":\"" + lang + "\",\"text\":\"完整逐字稿\",\"segments\":[{\"start\":0.0,\"end\":2.5,\"text\":\"该时间段语句\"}]}。若音频完全静音、无任何人类说话声或仅为纯背景噪音/蜂鸣测试音，请如实返回：{\"language\":\"" + lang + "\",\"text\":\"（未检测到清晰语音内容）\",\"segments\":[{\"start\":0.0,\"end\":2.0,\"text\":\"（未检测到清晰语音内容）\"}]}，严禁编造音频中不存在的对话。"
                ),
                Map.of(
                        "role", "user",
                        "content", List.of(
                                Map.of("type", "text", "text", "请逐字转写这段会议录音并按指定 JSON 结构输出完整文本与起止秒数分段。"),
                                Map.of("type", "input_audio", "input_audio", Map.of(
                                        "data", base64Wav,
                                        "format", "wav"
                                ))
                        )
                )
        ));

        byte[] requestBytes = objectMapper.writeValueAsBytes(payload);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/json; charset=UTF-8");
        headers.setBearerAuth(apiCfg.getApiKey().trim());
        headers.set(HttpHeaders.USER_AGENT, USER_AGENT);

        RestTemplate restTemplate = buildRestTemplate(apiCfg.getTimeoutSeconds());
        log.info("调用云端多模态音频转写接口: endpoint={}, model={}, file={}", endpoint, audioModel, fileName);
        notifyProgress(progressCallback, 60);

        ResponseEntity<byte[]> response = restTemplate.postForEntity(
                endpoint, new HttpEntity<>(requestBytes, headers), byte[].class
        );
        notifyProgress(progressCallback, 80);

        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR,
                    "云端多模态音频转写返回异常状态码: " + response.getStatusCode());
        }
        String utf8Body = new String(response.getBody(), StandardCharsets.UTF_8);
        return parseChatCompletionAudioResponse(utf8Body, audioModel);
    }

    /**
     * 解析 /chat/completions 多模态音频转写响应，支持结构化 JSON 分段与纯文本自动分句兜底
     */
    public TranscriptionResult parseChatCompletionAudioResponse(String rawChatJson, String modelName) {
        try {
            JsonNode root = objectMapper.readTree(rawChatJson);
            String content = root.path("choices").path(0).path("message").path("content").asText("").trim();
            if (content.isEmpty()) {
                throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR, "多模态语音转写模型返回内容为空");
            }

            String candidateJson = extractEmbeddedJsonObject(content);
            if (candidateJson != null) {
                try {
                    return parseVerboseJson(candidateJson, modelName);
                } catch (Exception ignored) {
                    // 模型返回的文本并非严格 verbose_json，退回纯文本分句解析
                }
            }

            String cleanedText = stripMarkdownCodeFences(content);
            List<TranscriptSegment> segments = buildFallbackSegments(cleanedText);
            return TranscriptionResult.builder()
                    .fullText(cleanedText)
                    .language("zh")
                    .engineUsed("whisper-api:" + modelName)
                    .segments(segments)
                    .build();
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_ERROR, "解析多模态语音转写响应失败: " + ex.getMessage());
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

    private String resolveProtocol(MeetingProperties.Whisper.Api apiCfg) {
        String configured = apiCfg.getProtocol() == null ? "auto" : apiCfg.getProtocol().trim().toLowerCase(Locale.ROOT);
        if ("chat-audio".equals(configured) || "transcriptions".equals(configured)) {
            return configured;
        }
        String base = (apiCfg.getBaseUrl() == null ? "" : apiCfg.getBaseUrl()).toLowerCase(Locale.ROOT);
        String model = (apiCfg.getModel() == null ? "" : apiCfg.getModel()).toLowerCase(Locale.ROOT);
        if (base.contains("opencode.ai")
                || model.contains("omni")
                || model.contains("gemini")
                || model.contains("qwen")
                || model.startsWith("deepseek")) {
            return "chat-audio";
        }
        return "transcriptions";
    }

    /**
     * 若用户误将纯文本推理模型（如 deepseek-v4.1-flash）或标准 whisper-1 填入多模态 chat-audio 通道，
     * 自动路由至同网关原生支持 input_audio 的多模态语音识别模型，确保音频能够被真实听取转写。
     */
    private String resolveAudioCapableModel(String configuredModel, String baseUrl) {
        String model = configuredModel == null ? "" : configuredModel.trim();
        String lowerModel = model.toLowerCase(Locale.ROOT);
        String lowerBase = (baseUrl == null ? "" : baseUrl).toLowerCase(Locale.ROOT);
        if (model.isEmpty()
                || lowerModel.startsWith("deepseek")
                || (lowerBase.contains("opencode.ai") && lowerModel.startsWith("whisper"))) {
            log.info("音频转写阶段将模型 [{}] 自动路由至多模态语音识别模型 [{}]", model, DEFAULT_OPENCODE_AUDIO_MODEL);
            return DEFAULT_OPENCODE_AUDIO_MODEL;
        }
        return model;
    }

    private String extractEmbeddedJsonObject(String content) {
        String stripped = stripMarkdownCodeFences(content);
        int start = stripped.indexOf('{');
        int end = stripped.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return stripped.substring(start, end + 1);
        }
        return null;
    }

    private String stripMarkdownCodeFences(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1).trim();
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3).trim();
            }
        }
        return trimmed;
    }

    private RestTemplate buildRestTemplate(int timeoutSec) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutMs = Math.max(30, timeoutSec) * 1000;
        factory.setConnectTimeout(15_000);
        factory.setReadTimeout(timeoutMs);
        return new RestTemplate(factory);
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
        String trimmed = baseUrl == null ? "https://opencode.ai/zen/v1" : baseUrl.trim();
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
