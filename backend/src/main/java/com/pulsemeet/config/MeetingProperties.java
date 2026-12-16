package com.pulsemeet.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * PulseMeet 系统自定义配置属性绑定
 */
@Data
@Component
@ConfigurationProperties(prefix = "meeting")
public class MeetingProperties {

    private Storage storage = new Storage();
    private Ffmpeg ffmpeg = new Ffmpeg();
    private Whisper whisper = new Whisper();
    private Llm llm = new Llm();
    private Limits limits = new Limits();

    @Data
    public static class Storage {
        private String rootDir = "D:/pulsemeet-storage";
    }

    @Data
    public static class Ffmpeg {
        private String path = "ffmpeg";
        private long timeoutSeconds = 600;
    }

    @Data
    public static class Whisper {
        /**
         * 策略切换：api | local
         */
        private String mode = "api";
        private Api api = new Api();
        private Local local = new Local();

        @Data
        public static class Api {
            /**
             * 云端音频转写协议：
             * - auto：根据网关地址与模型自动选择（OpenCode / 多模态模型走 chat-audio，标准 Whisper 走 transcriptions）
             * - transcriptions：标准 OpenAI /v1/audio/transcriptions Multipart 协议
             * - chat-audio：OpenCode / OpenAI 兼容 /v1/chat/completions 多模态 input_audio 协议
             */
            private String protocol = "auto";
            private String baseUrl = "https://opencode.ai/zen/v1";
            private String apiKey = "";
            private String model = "qwen3.8-omni-flash";
            private String fallbackModel = "gemini-3.8-flash";
            private String language = "zh";
            private int timeoutSeconds = 180;
        }

        @Data
        public static class Local {
            private String command = "whisper-cli";
            private String modelPath = "D:/pulsemeet-storage/models/ggml-base.bin";
            private String language = "zh";
            private long timeoutSeconds = 900;
        }
    }

    @Data
    public static class Llm {
        private boolean enabled = true;
        private String baseUrl = "https://opencode.ai/zen/v1";
        private String apiKey = "";
        private String model = "deepseek-v4.1-flash";
        private int timeoutSeconds = 120;
    }

    @Data
    public static class Limits {
        private int normalMaxDurationSec = 180;
        private int memberMaxDurationSec = 3600;
    }
}
