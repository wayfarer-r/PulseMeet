package com.pulsemeet.engine.whisper;

import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Whisper 语音转写抽象策略接口（策略模式）
 */
public interface TranscriptionService {

    /**
     * 策略模式标识："api" 或 "local"
     */
    String getMode();

    /**
     * 将 16kHz 单声道 WAV 音频转写为全文 + 带时间戳分段
     */
    TranscriptionResult transcribe(Path wavAudioPath, Consumer<Integer> progressCallback);
}
