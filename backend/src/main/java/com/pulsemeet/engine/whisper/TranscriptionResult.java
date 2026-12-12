package com.pulsemeet.engine.whisper;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Whisper 语音转写统一返回结果
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TranscriptionResult {

    private String fullText;
    private String language;
    private String engineUsed;
    private List<TranscriptSegment> segments;
}
