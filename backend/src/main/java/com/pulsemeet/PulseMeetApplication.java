package com.pulsemeet;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * PulseMeet AI 智能会议与 AI 纪要管理系统主启动类
 */
@SpringBootApplication
@MapperScan("com.pulsemeet.mapper")
@EnableAsync
public class PulseMeetApplication {

    public static void main(String[] args) {
        SpringApplication.run(PulseMeetApplication.class, args);
    }
}
