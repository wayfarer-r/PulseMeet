package com.pulsemeet.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 启动时幂等确保 meeting_room 在线会议房间表已存在，避免旧库未重新执行 schema.sql 时报错
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MeetingRoomSchemaInitializer implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS `meeting_room` (
                        `id`                       BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
                        `meeting_id`               BIGINT       NOT NULL COMMENT '关联会议记录 meeting_record.id（唯一）',
                        `host_user_id`             BIGINT       NOT NULL COMMENT '主持人用户ID',
                        `room_name`                VARCHAR(64)  NOT NULL COMMENT 'LiveKit 内部房间标识（随机生成）',
                        `meeting_code`             VARCHAR(16)  NOT NULL COMMENT '9位数字会议号（用于生成 /join/{code} 链接与口头报号）',
                        `password_hash`            VARCHAR(128) NULL     COMMENT '可选入会密码（BCrypt 哈希，无密码则为 NULL）',
                        `allow_participant_mic`    TINYINT      NOT NULL DEFAULT 1 COMMENT '是否允许参会者自由开麦：1-允许 0-全员禁麦',
                        `allow_participant_camera` TINYINT      NOT NULL DEFAULT 1 COMMENT '是否允许参会者开启摄像头：1-允许 0-禁止',
                        `room_status`              TINYINT      NOT NULL DEFAULT 0 COMMENT '房间状态：0-进行中 1-已结束 2-已超时关闭',
                        `started_at`               DATETIME     NOT NULL COMMENT '房间开启时间',
                        `expires_at`               DATETIME     NOT NULL COMMENT '房间到期时间（started_at + planned_duration_sec + 60s宽限）',
                        `ended_at`                 DATETIME     NULL     COMMENT '房间实际关闭时间',
                        `create_time`              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                        `update_time`              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                        PRIMARY KEY (`id`),
                        UNIQUE KEY `uk_meeting_room_meeting_id` (`meeting_id`),
                        UNIQUE KEY `uk_meeting_room_name` (`room_name`),
                        UNIQUE KEY `uk_meeting_room_code` (`meeting_code`),
                        KEY `idx_meeting_room_status_expire` (`room_status`, `expires_at`),
                        CONSTRAINT `fk_meeting_room_record` FOREIGN KEY (`meeting_id`) REFERENCES `meeting_record` (`id`) ON DELETE CASCADE,
                        CONSTRAINT `fk_meeting_room_host` FOREIGN KEY (`host_user_id`) REFERENCES `sys_user` (`id`) ON DELETE CASCADE
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='在线实时会议房间表'
                    """);
        } catch (Exception ex) {
            log.warn("检查/初始化 meeting_room 表结构失败: {}", ex.getMessage());
        }
    }
}
