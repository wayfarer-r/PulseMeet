package com.pulsemeet.engine.summary;

import com.pulsemeet.engine.whisper.TranscriptSegment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 本地规则摘要生成器（优雅降级兜底实现）
 * 当未配置大模型 API Key 或网络受限时自动接管，从逐字稿中提炼会议概述、核心要点与疑似待办。
 */
@Component
public class RuleBasedSummaryGenerator implements SummaryGenerator {

    private static final Pattern ACTION_HINT = Pattern.compile(
            "(需要|待办|负责|跟进|确认|安排|完成|提交|推进|下周|明天|今天|TODO|Action)",
            Pattern.CASE_INSENSITIVE
    );

    @Override
    public String generateSummaryMarkdown(String meetingTitle, String fullText, List<TranscriptSegment> segments) {
        String safeTitle = (meetingTitle == null || meetingTitle.isBlank()) ? "未命名会议" : meetingTitle.trim();
        if ((fullText == null || fullText.isBlank()) && (segments == null || segments.isEmpty())) {
            return """
                    ## 会议摘要
                    本次会议《%s》暂未识别到有效语音内容（可能全程静音或录音音量过低），可在编辑区手动补充纪要内容。

                    ## 核心要点
                    - 暂无语音要点识别记录

                    ## 待办事项
                    - [ ] 核对会议录音设备或点击「重新转录」
                    """.formatted(safeTitle);
        }

        List<String> sentences = collectCleanSentences(fullText, segments);
        String overview = buildOverview(safeTitle, sentences, segments);
        List<String> keyPoints = buildKeyPoints(sentences);
        List<String> actionItems = buildActionItems(sentences);

        StringBuilder md = new StringBuilder();
        md.append("## 会议摘要\n");
        md.append(overview).append("\n\n");

        md.append("## 核心要点\n");
        for (String pt : keyPoints) {
            md.append("- ").append(pt).append('\n');
        }
        md.append('\n');

        md.append("## 待办事项\n");
        if (actionItems.isEmpty()) {
            md.append("- [ ] 整理并复核本次会议结论与后续排期\n");
        } else {
            for (String item : actionItems) {
                md.append("- [ ] ").append(item).append('\n');
            }
        }
        md.append("\n> *注：当前摘要由本地规则引擎自动生成；配置大模型 API Key 后将自动升级为深度 AI 提炼。*");
        return md.toString();
    }

    private List<String> collectCleanSentences(String fullText, List<TranscriptSegment> segments) {
        Set<String> unique = new LinkedHashSet<>();
        if (segments != null && !segments.isEmpty()) {
            for (TranscriptSegment seg : segments) {
                if (seg.getText() != null && !seg.getText().isBlank()) {
                    unique.add(seg.getText().trim());
                }
            }
        }
        if (unique.isEmpty() && fullText != null) {
            for (String part : fullText.split("[\\r\\n。！？]+")) {
                String trimmed = part.trim();
                if (trimmed.length() >= 4) {
                    unique.add(trimmed);
                }
            }
        }
        return new ArrayList<>(unique);
    }

    private String buildOverview(String title, List<String> sentences, List<TranscriptSegment> segments) {
        int segCount = segments != null ? segments.size() : sentences.size();
        String lead = sentences.isEmpty() ? "" : sentences.get(0);
        if (lead.length() > 80) {
            lead = lead.substring(0, 80) + "…";
        }
        return String.format("会议《%s》共转录 %d 个语音分段。主要围绕「%s」展开讨论与记录。", title, segCount, lead);
    }

    private List<String> buildKeyPoints(List<String> sentences) {
        List<String> points = new ArrayList<>();
        int limit = Math.min(4, sentences.size());
        for (int i = 0; i < limit; i++) {
            String s = sentences.get(i);
            points.add(s.length() > 100 ? s.substring(0, 100) + "…" : s);
        }
        if (points.isEmpty()) {
            points.add("已完成语音逐字稿归档，请在下方时间轴查看完整内容。");
        }
        return points;
    }

    private List<String> buildActionItems(List<String> sentences) {
        List<String> actions = new ArrayList<>();
        for (String s : sentences) {
            if (ACTION_HINT.matcher(s).find()) {
                actions.add(s.length() > 90 ? s.substring(0, 90) + "…" : s);
                if (actions.size() >= 4) {
                    break;
                }
            }
        }
        return actions;
    }
}
