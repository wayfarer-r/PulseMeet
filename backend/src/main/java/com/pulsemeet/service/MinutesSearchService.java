package com.pulsemeet.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.StorageConfig;
import com.pulsemeet.dto.UpdateMinutesRequest;
import com.pulsemeet.engine.whisper.TranscriptSegment;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.mapper.MeetingMinutesMapper;
import com.pulsemeet.mapper.MeetingRecordMapper;
import com.pulsemeet.vo.MinutesDetailVO;
import com.pulsemeet.vo.MinutesListItemVO;
import com.pulsemeet.vo.MinutesSearchResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 会议纪要全文检索（MySQL ngram + LIKE 兜底）、命中片段摘录与在线编辑双重持久化服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinutesSearchService {

    private final MeetingMinutesMapper meetingMinutesMapper;
    private final MeetingRecordMapper meetingRecordMapper;
    private final MeetingService meetingService;
    private final MinutesPipelineService pipelineService;
    private final StorageConfig storageConfig;
    private final ObjectMapper objectMapper;

    /**
     * 关键字全文检索 + 日期范围 + 转录状态组合查询
     */
    public MinutesSearchResultVO search(
            Long userId,
            String rawKeyword,
            LocalDate startDate,
            LocalDate endDate,
            Integer status
    ) {
        String keyword = rawKeyword != null ? rawKeyword.trim() : "";
        String booleanKeyword = sanitizeBooleanModeKeyword(keyword);
        String likeKeyword = escapeLikeKeyword(keyword);
        LocalDateTime startTime = startDate != null ? startDate.atStartOfDay() : null;
        LocalDateTime endTime = endDate != null ? endDate.atTime(LocalTime.MAX) : null;

        List<MeetingMinutes> matchedList = meetingMinutesMapper.searchUserMinutes(
                userId, booleanKeyword, likeKeyword, startTime, endTime, status
        );

        if (matchedList.isEmpty()) {
            return MinutesSearchResultVO.builder()
                    .keyword(keyword)
                    .totalMeetings(0)
                    .totalMatches(0)
                    .items(List.of())
                    .build();
        }

        List<Long> meetingIds = matchedList.stream().map(MeetingMinutes::getMeetingId).toList();
        Map<Long, MeetingRecord> recordMap = meetingRecordMapper.selectBatchIds(meetingIds).stream()
                .collect(Collectors.toMap(MeetingRecord::getId, r -> r, (a, b) -> a));

        int totalMatches = 0;
        List<MinutesListItemVO> items = new java.util.ArrayList<>(matchedList.size());
        for (MeetingMinutes minutes : matchedList) {
            MeetingRecord rec = recordMap.get(minutes.getMeetingId());
            int hitCount = keyword.isEmpty() ? 0 : countOccurrences(minutes, keyword);
            totalMatches += hitCount;

            boolean hasVideo = rec != null && rec.getVideoPath() != null && !rec.getVideoPath().isBlank()
                    && Files.exists(storageConfig.resolveSafePath(rec.getVideoPath()));

            items.add(MinutesListItemVO.builder()
                    .id(minutes.getId())
                    .meetingId(minutes.getMeetingId())
                    .title(minutes.getTitle())
                    .snippet(extractSnippet(minutes, keyword))
                    .matchCount(hitCount)
                    .transcribeStatus(minutes.getTranscribeStatus())
                    .transcribeStatusLabel(pipelineService.statusLabel(minutes.getTranscribeStatus()))
                    .errorMsg(minutes.getErrorMsg())
                    .filePath(minutes.getFilePath())
                    .hasVideo(hasVideo)
                    .actualDurationSec(rec != null ? rec.getActualDurationSec() : 0)
                    .meetingStartTime(rec != null ? rec.getStartTime() : minutes.getCreateTime())
                    .createTime(minutes.getCreateTime())
                    .updateTime(minutes.getUpdateTime())
                    .build());
        }

        return MinutesSearchResultVO.builder()
                .keyword(keyword)
                .totalMeetings(items.size())
                .totalMatches(totalMatches)
                .items(items)
                .build();
    }

    /**
     * 在线编辑会议纪要并同步更新 MySQL 与本地 .md 归档文件（双重持久化一致性）
     */
    @Transactional(rollbackFor = Exception.class)
    public MinutesDetailVO updateMinutes(Long userId, Long meetingId, UpdateMinutesRequest req) {
        MeetingRecord record = meetingService.requireOwnedMeeting(userId, meetingId);
        MeetingMinutes minutes = meetingMinutesMapper.selectOne(
                new LambdaQueryWrapper<MeetingMinutes>().eq(MeetingMinutes::getMeetingId, meetingId)
        );
        if (minutes == null) {
            minutes = new MeetingMinutes();
            minutes.setMeetingId(meetingId);
            minutes.setUserId(userId);
            minutes.setTitle(req.getTitle().trim());
            minutes.setTranscribeStatus(MinutesPipelineService.STATUS_COMPLETED);
            meetingMinutesMapper.insert(minutes);
        }

        String trimmedTitle = req.getTitle().trim();
        String previousContent = minutes.getContent() != null ? minutes.getContent().trim() : "";
        String nextContent = req.getContent() != null ? req.getContent().trim() : "";

        minutes.setTitle(trimmedTitle);
        minutes.setSummaryMd(req.getSummaryMd() != null ? req.getSummaryMd().trim() : "");
        minutes.setContent(nextContent);

        List<TranscriptSegment> effectiveSegments;
        if (req.getSegments() != null) {
            effectiveSegments = req.getSegments();
            try {
                minutes.setSegmentsJson(objectMapper.writeValueAsString(effectiveSegments));
            } catch (Exception ex) {
                throw new BusinessException(ErrorCode.PARAM_ERROR, "分段 JSON 序列化失败: " + ex.getMessage());
            }
        } else if (!nextContent.equals(previousContent)) {
            // 在线编辑修改了正文且未提交新分段时，清空已过期的旧分段，保证详情页、本地归档与导出一致
            effectiveSegments = List.of();
            minutes.setSegmentsJson(null);
        } else {
            effectiveSegments = pipelineService.parseSegmentsJson(minutes.getSegmentsJson());
        }

        if (!minutes.getContent().isBlank() || !minutes.getSummaryMd().isBlank()) {
            minutes.setTranscribeStatus(MinutesPipelineService.STATUS_COMPLETED);
            minutes.setErrorMsg(null);
        }

        // 同步更新会议主表标题保持一致
        if (!trimmedTitle.equals(record.getTitle())) {
            record.setTitle(trimmedTitle);
            meetingRecordMapper.updateById(record);
        }

        try {
            String filePath = pipelineService.persistLocalMinutesFile(record, minutes, effectiveSegments);
            minutes.setFilePath(filePath);
        } catch (IOException ex) {
            log.error("编辑保存纪要时写入本地归档文件失败: meetingId={}", meetingId, ex);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "同步更新本地归档文件失败: " + ex.getMessage());
        }

        meetingMinutesMapper.updateById(minutes);
        log.info("用户在线编辑并双重持久化会议纪要成功: meetingId={}, userId={}", meetingId, userId);
        return pipelineService.toDetailVO(record, minutes);
    }

    /**
     * 摘录包含关键字的上下文片段（前后各约 42 字符）
     */
    public String extractSnippet(MeetingMinutes minutes, String keyword) {
        String content = minutes.getContent() != null ? minutes.getContent().replaceAll("\\s+", " ").trim() : "";
        String summary = minutes.getSummaryMd() != null ? minutes.getSummaryMd().replace("#", "").replaceAll("\\s+", " ").trim() : "";
        String fallback = !content.isEmpty() ? content : summary;

        if (keyword == null || keyword.isBlank()) {
            return fallback.length() > 110 ? fallback.substring(0, 110) + "…" : fallback;
        }

        String lowerKey = keyword.toLowerCase(Locale.ROOT);
        String target = content;
        int pos = target.toLowerCase(Locale.ROOT).indexOf(lowerKey);
        if (pos < 0) {
            target = summary;
            pos = target.toLowerCase(Locale.ROOT).indexOf(lowerKey);
        }
        if (pos < 0) {
            return fallback.length() > 110 ? fallback.substring(0, 110) + "…" : fallback;
        }

        int start = Math.max(0, pos - 38);
        int end = Math.min(target.length(), pos + keyword.length() + 56);
        String prefix = start > 0 ? "…" : "";
        String suffix = end < target.length() ? "…" : "";
        return prefix + target.substring(start, end).trim() + suffix;
    }

    public int countOccurrences(MeetingMinutes minutes, String keyword) {
        if (keyword == null || keyword.isBlank()) return 0;
        String lowerKey = keyword.toLowerCase(Locale.ROOT);
        return countInText(minutes.getTitle(), lowerKey)
                + countInText(minutes.getSummaryMd(), lowerKey)
                + countInText(minutes.getContent(), lowerKey);
    }

    private int countInText(String text, String lowerKey) {
        if (text == null || text.isEmpty()) return 0;
        String lower = text.toLowerCase(Locale.ROOT);
        int count = 0;
        int from = 0;
        while ((from = lower.indexOf(lowerKey, from)) != -1) {
            count++;
            from += lowerKey.length();
        }
        return count;
    }

    private String sanitizeBooleanModeKeyword(String keyword) {
        if (keyword == null || keyword.isEmpty()) {
            return "";
        }
        String cleaned = keyword.replaceAll("[+\\-><()~*\"@\\\\]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return cleaned.length() >= 2 ? cleaned : "";
    }

    private String escapeLikeKeyword(String keyword) {
        if (keyword == null || keyword.isEmpty()) {
            return "";
        }
        return keyword.replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }
}
