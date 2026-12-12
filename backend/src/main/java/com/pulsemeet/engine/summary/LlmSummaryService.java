package com.pulsemeet.engine.summary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsemeet.config.MeetingProperties;
import com.pulsemeet.engine.whisper.TranscriptSegment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 大模型 AI 纪要增强服务（支持 OpenAI Chat Completions 兼容接口 + 自动优雅降级）
 */
@Slf4j
@Primary
@Service
@RequiredArgsConstructor
public class LlmSummaryService implements SummaryGenerator {

    private final MeetingProperties meetingProperties;
    private final RuleBasedSummaryGenerator ruleFallback;
    private final ObjectMapper objectMapper;

    @Override
    public String generateSummaryMarkdown(String meetingTitle, String fullText, List<TranscriptSegment> segments) {
        MeetingProperties.Llm llmCfg = meetingProperties.getLlm();
        boolean canCallLlm = llmCfg.isEnabled()
                && llmCfg.getApiKey() != null
                && !llmCfg.getApiKey().isBlank()
                && fullText != null
                && !fullText.isBlank();

        if (!canCallLlm) {
            log.info("未开启 LLM 纪要增强或未配置 API Key，优雅降级为本地规则摘要");
            return ruleFallback.generateSummaryMarkdown(meetingTitle, fullText, segments);
        }

        try {
            String endpoint = normalizeBaseUrl(llmCfg.getBaseUrl()) + "/chat/completions";
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(llmCfg.getApiKey().trim());

            String truncatedTranscript = fullText.length() > 12_000
                    ? fullText.substring(0, 12_000) + "\n（内容较长，后续已截断）"
                    : fullText;

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", llmCfg.getModel());
            payload.put("temperature", 0.3);
            payload.put("messages", List.of(
                    Map.of("role", "system", "content",
                            "你是专业的中文智能会议纪要助手。请根据会议逐字稿输出结构清晰、简洁准确的 Markdown 纪要，包含三个二级标题：## 会议摘要、## 核心结论、## 待办事项（使用 - [ ] 列表）。不要编造逐字稿里没有的信息。"),
                    Map.of("role", "user", "content",
                            "会议标题：" + meetingTitle + "\n\n会议逐字稿：\n" + truncatedTranscript)
            ));

            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            int timeoutMs = Math.max(15, llmCfg.getTimeoutSeconds()) * 1000;
            factory.setConnectTimeout(10_000);
            factory.setReadTimeout(timeoutMs);
            RestTemplate restTemplate = new RestTemplate(factory);

            log.info("调用 LLM 生成结构化纪要: model={}", llmCfg.getModel());
            ResponseEntity<String> resp = restTemplate.postForEntity(
                    endpoint, new HttpEntity<>(payload, headers), String.class
            );

            if (resp.getStatusCode().is2xxSuccessful() && resp.getBody() != null) {
                JsonNode root = objectMapper.readTree(resp.getBody());
                String content = root.path("choices").path(0).path("message").path("content").asText("").trim();
                if (!content.isBlank()) {
                    return content;
                }
            }
            log.warn("LLM 返回内容为空，降级为本地规则摘要");
        } catch (Exception ex) {
            log.warn("调用 LLM 生成纪要失败（{}），已自动优雅降级为本地规则摘要", ex.getMessage());
        }
        return ruleFallback.generateSummaryMarkdown(meetingTitle, fullText, segments);
    }

    private String normalizeBaseUrl(String baseUrl) {
        String trimmed = baseUrl == null ? "https://api.deepseek.com/v1" : baseUrl.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
