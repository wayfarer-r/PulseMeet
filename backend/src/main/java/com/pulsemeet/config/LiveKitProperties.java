package com.pulsemeet.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 在线实时会议链接与 LiveKit SFU 连接配置
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "pulsemeet")
public class LiveKitProperties {

    /**
     * 对外拼接邀请链接的前端基准地址（留空时自动按请求来源或本机局域网 IP 探测）
     */
    private String publicBaseUrl = "";

    private LiveKitConfig livekit = new LiveKitConfig();

    @Data
    public static class LiveKitConfig {
        private String apiUrl = "http://127.0.0.1:7880";
        private String clientUrl = "";
        private String apiKey = "devkey";
        private String apiSecret = "secret";
        private long tokenTtlSeconds = 7200L;
    }
}
