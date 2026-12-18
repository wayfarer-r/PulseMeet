-- ============================================================================
-- PulseMeet AI - 智能会议与 AI 纪要管理系统 数据库初始化脚本 (MySQL 8.0)
-- ============================================================================

CREATE DATABASE IF NOT EXISTS `pulse_meet`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE `pulse_meet`;

-- 1. 用户与会员表
CREATE TABLE IF NOT EXISTS `sys_user` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `username`          VARCHAR(64)  NOT NULL COMMENT '登录账号（唯一）',
    `password_hash`     VARCHAR(128) NOT NULL COMMENT 'BCrypt 密码摘要',
    `member_name`       VARCHAR(64)  NOT NULL COMMENT '会员名称 / 昵称',
    `contact`           VARCHAR(64)  NOT NULL COMMENT '联系方式（手机号或邮箱）',
    `user_type`         TINYINT      NOT NULL DEFAULT 0 COMMENT '用户类型：0-普通用户 1-会员用户',
    `member_start_time` DATETIME     NULL COMMENT '会员生效开始时间',
    `member_end_time`   DATETIME     NULL COMMENT '会员有效期结束时间',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_sys_user_username` (`username`),
    KEY `idx_sys_user_type_end` (`user_type`, `member_end_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户与会员表';

-- 2. 会员充值记录表
CREATE TABLE IF NOT EXISTS `member_recharge_log` (
    `id`              BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`         BIGINT         NOT NULL COMMENT '用户ID',
    `plan_code`       VARCHAR(32)    NOT NULL COMMENT '套餐编码：MONTH / QUARTER / YEAR',
    `plan_name`       VARCHAR(64)    NOT NULL COMMENT '套餐名称',
    `add_days`        INT            NOT NULL COMMENT '本次增加有效天数',
    `amount`          DECIMAL(10, 2) NOT NULL COMMENT '模拟支付金额（元）',
    `before_end_time` DATETIME       NULL COMMENT '充值前会员截止时间',
    `after_end_time`  DATETIME       NOT NULL COMMENT '充值后会员截止时间',
    `create_time`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '充值时间',
    PRIMARY KEY (`id`),
    KEY `idx_recharge_user_time` (`user_id`, `create_time`),
    CONSTRAINT `fk_recharge_user` FOREIGN KEY (`user_id`) REFERENCES `sys_user` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会员充值记录表';

-- 3. 会议记录表
CREATE TABLE IF NOT EXISTS `meeting_record` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`              BIGINT       NOT NULL COMMENT '发起人用户ID',
    `title`                VARCHAR(200) NOT NULL COMMENT '会议标题',
    `planned_duration_sec` INT          NOT NULL DEFAULT 180 COMMENT '计划倒计时时长（秒）',
    `actual_duration_sec`  INT          NOT NULL DEFAULT 0 COMMENT '实际录制时长（秒）',
    `video_path`           VARCHAR(512) NULL COMMENT '本地标准 MP4 视频相对/规范路径',
    `audio_path`           VARCHAR(512) NULL COMMENT '本地 16kHz 单声道 WAV 音频路径',
    `meeting_status`       TINYINT      NOT NULL DEFAULT 0 COMMENT '会议状态：0-进行中 1-转码处理中 2-已完成 3-异常',
    `start_time`           DATETIME     NOT NULL COMMENT '会议开始时间',
    `end_time`             DATETIME     NULL COMMENT '会议结束时间',
    `create_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '记录创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_meeting_user_create` (`user_id`, `create_time`),
    KEY `idx_meeting_status` (`meeting_status`),
    CONSTRAINT `fk_meeting_user` FOREIGN KEY (`user_id`) REFERENCES `sys_user` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会议记录表';

-- 4. 会议纪要表（含 MySQL 8.0 ngram 中文全文索引）
CREATE TABLE IF NOT EXISTS `meeting_minutes` (
    `id`                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `meeting_id`        BIGINT        NOT NULL COMMENT '关联会议ID（唯一）',
    `user_id`           BIGINT        NOT NULL COMMENT '所属用户ID',
    `title`             VARCHAR(200)  NOT NULL COMMENT '会议纪要标题',
    `content`           LONGTEXT      NULL COMMENT 'Whisper 转录完整文本',
    `segments_json`     JSON          NULL COMMENT '带时间戳分段 JSON 列表',
    `summary_md`        TEXT          NULL COMMENT 'AI 结构化摘要 Markdown',
    `file_path`         VARCHAR(512)  NULL COMMENT '本地归档纪要文件(.md/.txt)路径',
    `transcribe_status` TINYINT       NOT NULL DEFAULT 0 COMMENT '转录状态：0-待转录 1-转录中 2-已完成 3-失败',
    `error_msg`         VARCHAR(1000) NULL COMMENT '失败错误信息',
    `create_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_minutes_meeting_id` (`meeting_id`),
    KEY `idx_minutes_user_create` (`user_id`, `create_time`),
    KEY `idx_minutes_status` (`transcribe_status`),
    FULLTEXT KEY `ft_minutes_title_content` (`title`, `content`) WITH PARSER ngram,
    CONSTRAINT `fk_minutes_meeting` FOREIGN KEY (`meeting_id`) REFERENCES `meeting_record` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_minutes_user` FOREIGN KEY (`user_id`) REFERENCES `sys_user` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会议纪要表';

-- 5. 在线实时会议房间表（与 meeting_record 一对一解耦，不侵入录制转码状态机）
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='在线实时会议房间表';
