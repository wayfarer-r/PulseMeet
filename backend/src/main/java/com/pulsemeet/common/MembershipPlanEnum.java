package com.pulsemeet.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 会员套餐枚举配置
 * <p>
 * 严格遵循实训需求：月会员 30 天、季度会员 90 天、年会员 120 天。
 * 如后续答辩或业务调整年会员为 365 天，仅需修改 YEAR 枚举中的 days 字段即可全局生效。
 * </p>
 */
@Getter
@AllArgsConstructor
public enum MembershipPlanEnum {

    MONTH(
            "MONTH",
            "月度会员",
            30,
            new BigDecimal("29.00"),
            "按月灵活续费，即时累加时长",
            false,
            List.of(
                    "单次会议最长 60 分钟倒计时",
                    "FFmpeg 高清 MP4 封装与 WAV 抽离",
                    "Whisper 语音转录与关键字全文检索"
            )
    ),
    QUARTER(
            "QUARTER",
            "季度会员",
            90,
            new BigDecimal("79.00"),
            "长效协作首选，全功能畅享无限制",
            true,
            List.of(
                    "单次会议最长 60 分钟倒计时",
                    "FFmpeg 自动归档与分片极速回放",
                    "Whisper 高精度转写 + AI 结构化纪要"
            )
    ),
    /**
     * 注：按实训需求原文设为 120 天；若需调整为 365 天，直接将此处 120 改为 365 即可。
     */
    YEAR(
            "YEAR",
            "年度会员",
            120,
            new BigDecimal("199.00"),
            "长周期会员专享，持续畅享智能会议",
            false,
            List.of(
                    "包含季度会员全部核心权益",
                    "优先大文件转码与 Whisper 转录通道",
                    "历史纪要双重持久化永久留存"
            )
    );

    private final String code;
    private final String name;
    private final int days;
    private final BigDecimal amount;
    private final String description;
    private final boolean recommended;
    private final List<String> features;

    public static Optional<MembershipPlanEnum> fromCode(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(item -> item.code.equalsIgnoreCase(code.trim()))
                .findFirst();
    }
}
