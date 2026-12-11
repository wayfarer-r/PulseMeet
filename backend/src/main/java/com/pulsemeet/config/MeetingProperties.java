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
            private String baseUrl = "https://api.openai.com/v1";
            private String apiKey = "";
            private String model = "whisper-1";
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
        private boolean enabled = false;
        private String baseUrl = "https://api.deepseek.com/v1";
        private String apiKey = "";
        private String model = "deepseek-chat";
        private int timeoutSeconds = 90;
    }

    @Data
    public static class Limits {
        private int normalMaxDurationSec = 180;
        private int memberMaxDurationSec = 3600;
    }
}
