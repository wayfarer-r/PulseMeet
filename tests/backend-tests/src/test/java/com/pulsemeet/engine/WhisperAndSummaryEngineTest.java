package com.pulsemeet.engine;

import com.pulsemeet.engine.summary.LlmSummaryService;
import com.pulsemeet.engine.summary.RuleBasedSummaryGenerator;
import com.pulsemeet.engine.whisper.ApiWhisperStrategy;
import com.pulsemeet.engine.whisper.LocalWhisperStrategy;
import com.pulsemeet.engine.whisper.TranscriptSegment;
import com.pulsemeet.engine.whisper.TranscriptionResult;
import com.pulsemeet.engine.whisper.WhisperStrategyRouter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@DisplayName("Whisper 双策略解析与摘要降级单元测试")
class WhisperAndSummaryEngineTest {

    @Autowired
    private ApiWhisperStrategy apiWhisperStrategy;
    @Autowired
    private LocalWhisperStrategy localWhisperStrategy;
    @Autowired
    private WhisperStrategyRouter whisperRouter;
    @Autowired
    private RuleBasedSummaryGenerator ruleSummaryGenerator;
    @Autowired
    private LlmSummaryService llmSummaryService;

    @Test
    @DisplayName("ApiWhisperStrategy 精确解析 OpenAI verbose_json 时间戳分段")
    void parsesOpenAiVerboseJsonSegments() {
        String sampleJson = """
                {
                  "language": "zh",
                  "text": "大家好，今天同步预算审批进度。王磊需要明天提交明细表。",
                  "segments": [
                    {"id": 0, "start": 0.0, "end": 4.5, "text": "大家好，今天同步预算审批进度。"},
                    {"id": 1, "start": 4.5, "end": 9.25, "text": "王磊需要明天提交明细表。"}
                  ]
                }
                """;

        TranscriptionResult result = apiWhisperStrategy.parseVerboseJson(sampleJson, "whisper-1");

        assertThat(result.getFullText()).contains("预算审批");
        assertThat(result.getSegments()).hasSize(2);
        assertThat(result.getSegments().get(0).formatStartTimestamp()).isEqualTo("00:00");
        assertThat(result.getSegments().get(1).getStartSec()).isEqualTo(4.5);
        assertThat(result.getSegments().get(1).getEndSec()).isEqualTo(9.25);
        assertThat(result.getSegments().get(1).getText()).isEqualTo("王磊需要明天提交明细表。");
    }

    @Test
    @DisplayName("LocalWhisperStrategy 精确解析 whisper.cpp 毫秒偏移 JSON")
    void parsesWhisperCppOffsetsJson() {
        String sampleCppJson = """
                {
                  "transcription": [
                    {"offsets": {"from": 12000, "to": 18500}, "text": "离线 whisper.cpp 转录正常。"},
                    {"offsets": {"from": 75000, "to": 82000}, "text": "下周二负责安排二次复盘。"}
                  ]
                }
                """;

        TranscriptionResult result = localWhisperStrategy.parseWhisperCppJson(sampleCppJson, "zh");

        assertThat(result.getEngineUsed()).isEqualTo("whisper-local");
        assertThat(result.getSegments()).hasSize(2);
        assertThat(result.getSegments().get(0).getStartSec()).isEqualTo(12.0);
        assertThat(result.getSegments().get(0).formatStartTimestamp()).isEqualTo("00:12");
        assertThat(result.getSegments().get(1).getStartSec()).isEqualTo(75.0);
        assertThat(result.getSegments().get(1).formatStartTimestamp()).isEqualTo("01:15");
    }

    @Test
    @DisplayName("未配置大模型 Key 时 LlmSummaryService 优雅降级为本地规则结构化摘要")
    void llmSummaryGracefullyDegradesToRuleBasedMarkdown() {
        List<TranscriptSegment> segments = List.of(
                TranscriptSegment.builder().id(0).startSec(0).endSec(5).text("本次会议明确第三季度预算审批优化方案。").build(),
                TranscriptSegment.builder().id(1).startSec(5).endSec(12).text("张伟需要明天完成 FFmpeg 多轨参数验证并提交报告。").build()
        );
        String fullText = "本次会议明确第三季度预算审批优化方案。\n张伟需要明天完成 FFmpeg 多轨参数验证并提交报告。";

        String mdFromLlm = llmSummaryService.generateSummaryMarkdown("Q3 预算审批会议", fullText, segments);
        String mdFromRule = ruleSummaryGenerator.generateSummaryMarkdown("Q3 预算审批会议", fullText, segments);

        assertThat(mdFromLlm).isEqualTo(mdFromRule);
        assertThat(mdFromLlm).contains("## 会议摘要");
        assertThat(mdFromLlm).contains("## 核心要点");
        assertThat(mdFromLlm).contains("## 待办事项");
        assertThat(mdFromLlm).contains("张伟需要明天完成 FFmpeg 多轨参数验证并提交报告。");
    }

    @Test
    @DisplayName("WhisperStrategyRouter 正确解析默认策略路由")
    void routerResolvesConfiguredMode() {
        assertThat(whisperRouter.resolveActiveStrategy().getMode()).isIn("api", "local");
    }
}
