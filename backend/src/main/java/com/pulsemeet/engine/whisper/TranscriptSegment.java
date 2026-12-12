package com.pulsemeet.engine.whisper;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Whisper 带时间戳的单个语音分段
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TranscriptSegment {

    private int id;

    /**
     * 起始时间（秒，支持小数精度）
     */
    private double startSec;

    /**
     * 结束时间（秒，支持小数精度）
     */
    private double endSec;

    /**
     * 本段转录文本
     */
    private String text;

    public String formatStartTimestamp() {
        int totalSec = Math.max(0, (int) Math.floor(startSec));
        int h = totalSec / 3600;
        int m = (totalSec % 3600) / 60;
        int s = totalSec % 60;
        return h > 0
                ? String.format("%02d:%02d:%02d", h, m, s)
                : String.format("%02d:%02d", m, s);
    }
}
