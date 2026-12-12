package com.pulsemeet.engine.summary;

import com.pulsemeet.engine.whisper.TranscriptSegment;

import java.util.List;

/**
 * 会议纪要结构化摘要生成接口
 */
public interface SummaryGenerator {

    String generateSummaryMarkdown(String meetingTitle, String fullText, List<TranscriptSegment> segments);
}
