package com.pulsemeet;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * PulseMeet AI 智能会议与 AI 纪要管理系统主启动类
 */
@SpringBootApplication
@MapperScan("com.pulsemeet.mapper")
@EnableAsync
@EnableScheduling
public class PulseMeetApplication {

    public static void main(String[] args) {
        // Windows 环境下优先 IPv4 并启用系统代理感知，避免 IPv6 半通或代理开启时 Java 报 Network is unreachable
        if (System.getProperty("java.net.preferIPv4Stack") == null) {
            System.setProperty("java.net.preferIPv4Stack", "true");
        }
        if (System.getProperty("java.net.useSystemProxies") == null) {
            System.setProperty("java.net.useSystemProxies", "true");
        }
        SpringApplication.run(PulseMeetApplication.class, args);
    }
}
