package com.pulsemeet.engine.whisper;

import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.MeetingProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/**
 * Whisper 策略上下文路由器
 * 根据 application.yml 中 meeting.whisper.mode=api|local 动态选择对应实现
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WhisperStrategyRouter {

    private final List<TranscriptionService> strategies;
    private final MeetingProperties meetingProperties;

    public TranscriptionService resolveActiveStrategy() {
        String configuredMode = meetingProperties.getWhisper().getMode();
        String targetMode = (configuredMode == null || configuredMode.isBlank()) ? "api" : configuredMode.trim();

        return strategies.stream()
                .filter(s -> s.getMode().equalsIgnoreCase(targetMode))
                .findFirst()
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.TRANSCRIBE_ERROR,
                        "不支持的 Whisper 转录模式: " + targetMode + "（仅支持 api 或 local）"
                ));
    }

    public TranscriptionResult transcribe(Path wavAudioPath, Consumer<Integer> progressCallback) {
        TranscriptionService strategy = resolveActiveStrategy();
        log.info("使用 Whisper 策略 [{}] 执行语音转写: {}", strategy.getMode(), wavAudioPath.getFileName());
        return strategy.transcribe(wavAudioPath, progressCallback);
    }
}
