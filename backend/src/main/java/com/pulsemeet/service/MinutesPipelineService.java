package com.pulsemeet.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.StorageConfig;
import com.pulsemeet.engine.summary.SummaryGenerator;
import com.pulsemeet.engine.whisper.TranscriptSegment;
import com.pulsemeet.engine.whisper.TranscriptionResult;
import com.pulsemeet.engine.whisper.WhisperStrategyRouter;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.event.MeetingMediaReadyEvent;
import com.pulsemeet.mapper.MeetingMinutesMapper;
import com.pulsemeet.mapper.MeetingRecordMapper;
import com.pulsemeet.sse.MinutesProgressSseManager;
import com.pulsemeet.vo.MinutesDetailVO;
import com.pulsemeet.vo.MinutesListItemVO;
import com.pulsemeet.vo.TranscribeProgressVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

/**
 * 会议纪要异步转录流水线、SSE 进度广播与双重持久化核心服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinutesPipelineService {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_TRANSCRIBING = 1;
    public static final int STATUS_COMPLETED = 2;
    public static final int STATUS_FAILED = 3;

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter DISPLAY_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MeetingRecordMapper meetingRecordMapper;
    private final MeetingMinutesMapper meetingMinutesMapper;
    private final MeetingService meetingService;
    private final WhisperStrategyRouter whisperRouter;
    private final SummaryGenerator summaryGenerator;
    private final StorageConfig storageConfig;
    private final MinutesProgressSseManager sseManager;
    private final ObjectMapper objectMapper;

    @Qualifier("transcribeTaskExecutor")
    private final Executor transcribeTaskExecutor;

    /**
     * 防止同一场会议被并发重复转录的内存互斥集
     */
    private final Set<Long> runningMeetings = ConcurrentHashMap.newKeySet();

    /**
     * 订阅“会议录制与 FFmpeg 落盘完成”事件，自动在独立 AI 线程池执行异步 Whisper 转录
     */
    @Async("transcribeTaskExecutor")
    @EventListener
    public void onMeetingMediaReady(MeetingMediaReadyEvent event) {
        log.info("接收到会议媒体就绪事件，启动异步 Whisper 纪要流水线: meetingId={}", event.getMeetingId());
        executePipeline(event.getMeetingId());
    }

    /**
     * 手动触发 / 重新转录（历史记录页或失败重试按钮调用）
     */
    public TranscribeProgressVO triggerManualTranscribe(Long userId, Long meetingId) {
        MeetingRecord record = meetingService.requireOwnedMeeting(userId, meetingId);
        if (record.getAudioPath() == null || record.getAudioPath().isBlank()) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "该会议缺少 WAV 音频文件，无法转录");
        }
        if (runningMeetings.contains(meetingId)) {
            throw new BusinessException(ErrorCode.TRANSCRIBE_IN_PROGRESS);
        }

        MeetingMinutes minutes = getOrInitMinutes(record);
        minutes.setTranscribeStatus(STATUS_TRANSCRIBING);
        minutes.setErrorMsg(null);
        meetingMinutesMapper.updateById(minutes);

        sseManager.publish(meetingId, "PENDING", "已加入队列", 10, STATUS_TRANSCRIBING, "正在启动 Whisper 语音转写任务...");
        transcribeTaskExecutor.execute(() -> executePipeline(meetingId));

        return sseManager.getLatestSnapshot(meetingId);
    }

    /**
     * 订阅某场会议的 SSE 实时转录进度（建立连接时立即补发当前状态快照）
     */
    public SseEmitter subscribeProgress(Long userId, Long meetingId) {
        MeetingRecord record = meetingService.requireOwnedMeeting(userId, meetingId);
        MeetingMinutes minutes = getOrInitMinutes(record);
        TranscribeProgressVO dbSnapshot = buildSnapshotFromEntity(meetingId, minutes);
        return sseManager.subscribe(meetingId, dbSnapshot);
    }

    /**
     * 查询单场会议的纪要详情
     */
    public MinutesDetailVO getMinutesDetail(Long userId, Long meetingId) {
        MeetingRecord record = meetingService.requireOwnedMeeting(userId, meetingId);
        MeetingMinutes minutes = getOrInitMinutes(record);
        return toDetailVO(record, minutes);
    }

    /**
     * 查询当前用户的所有会议纪要列表
     */
    public List<MinutesListItemVO> listUserMinutes(Long userId) {
        List<MeetingMinutes> minutesList = meetingMinutesMapper.selectList(
                new LambdaQueryWrapper<MeetingMinutes>()
                        .eq(MeetingMinutes::getUserId, userId)
                        .orderByDesc(MeetingMinutes::getCreateTime)
                        .orderByDesc(MeetingMinutes::getId)
                        .last("LIMIT 100")
        );
        if (minutesList.isEmpty()) {
            return List.of();
        }
        List<Long> meetingIds = minutesList.stream().map(MeetingMinutes::getMeetingId).toList();
        Map<Long, MeetingRecord> recordMap = meetingRecordMapper.selectBatchIds(meetingIds).stream()
                .collect(Collectors.toMap(MeetingRecord::getId, r -> r, (a, b) -> a));

        return minutesList.stream()
                .map(m -> toListItemVO(m, recordMap.get(m.getMeetingId())))
                .toList();
    }

    /**
     * 导出纪要文本（支持 md / txt 格式）
     */
    public String renderExportContent(Long userId, Long meetingId, String format) {
        MeetingRecord record = meetingService.requireOwnedMeeting(userId, meetingId);
        MeetingMinutes minutes = getOrInitMinutes(record);
        List<TranscriptSegment> segments = parseSegmentsJson(minutes.getSegmentsJson());

        if ("txt".equalsIgnoreCase(format)) {
            return buildPlainTextDocument(minutes.getTitle(), record.getStartTime(), minutes.getSummaryMd(), minutes.getContent(), segments);
        }
        return buildMarkdownDocument(minutes.getTitle(), record.getStartTime(), minutes.getSummaryMd(), minutes.getContent(), segments);
    }

    /**
     * 将纪要归档写入本地文件目录（双重持久化之一）
     */
    public String persistLocalMinutesFile(MeetingRecord record, MeetingMinutes minutes, List<TranscriptSegment> segments) throws IOException {
        String markdown = buildMarkdownDocument(
                minutes.getTitle(),
                record.getStartTime(),
                minutes.getSummaryMd(),
                minutes.getContent(),
                segments
        );
        Path targetFile;
        if (minutes.getFilePath() != null && !minutes.getFilePath().isBlank()) {
            targetFile = storageConfig.resolveSafePath(minutes.getFilePath());
        } else {
            String filename = "minutes_" + record.getId() + "_" + LocalDateTime.now().format(FILE_TS) + ".md";
            targetFile = storageConfig.getMinutesDir().resolve(filename);
        }
        Files.createDirectories(targetFile.getParent());
        Files.writeString(targetFile, markdown, StandardCharsets.UTF_8);
        return storageConfig.toRelativePath(targetFile);
    }

    /**
     * 核心异步转录流水线：
     * 准备音频(20%) -> Whisper 转写(40%..80%) -> 结构化摘要生成(88%) -> DB + 本地文件双重持久化(100%)
     */
    public void executePipeline(Long meetingId) {
        if (!runningMeetings.add(meetingId)) {
            log.info("会议 {} 已在转录流水线中，跳过重复执行", meetingId);
            return;
        }

        MeetingRecord record = meetingRecordMapper.selectById(meetingId);
        if (record == null) {
            runningMeetings.remove(meetingId);
            return;
        }
        MeetingMinutes minutes = getOrInitMinutes(record);

        try {
            minutes.setTranscribeStatus(STATUS_TRANSCRIBING);
            minutes.setErrorMsg(null);
            meetingMinutesMapper.updateById(minutes);

            sseManager.publish(meetingId, "PREPARING_AUDIO", "音频校验中", 20, STATUS_TRANSCRIBING,
                    "正在加载 FFmpeg 抽离的 16kHz 单声道 WAV 音频...");

            if (record.getAudioPath() == null || record.getAudioPath().isBlank()) {
                throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "未找到会议 WAV 音频文件路径");
            }
            Path wavPath = storageConfig.resolveSafePath(record.getAudioPath());
            if (!Files.exists(wavPath)) {
                throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "本地 WAV 音频文件不存在: " + wavPath);
            }

            sseManager.publish(meetingId, "TRANSCRIBING", "Whisper 转写中", 40, STATUS_TRANSCRIBING,
                    "正在调用 Whisper 语音引擎解析带时间戳逐字稿...");

            TranscriptionResult transcription = whisperRouter.transcribe(wavPath, pct ->
                    sseManager.publish(meetingId, "TRANSCRIBING", "Whisper 转写中", pct, STATUS_TRANSCRIBING,
                            "Whisper 引擎语音识别处理中...")
            );

            sseManager.publish(meetingId, "SUMMARIZING", "纪要生成中", 88, STATUS_TRANSCRIBING,
                    "正在提炼会议结构化摘要并写入双重持久化存储...");

            List<TranscriptSegment> segments = transcription.getSegments() != null
                    ? transcription.getSegments()
                    : List.of();
            String fullText = transcription.getFullText() != null ? transcription.getFullText() : "";
            String summaryMd = summaryGenerator.generateSummaryMarkdown(record.getTitle(), fullText, segments);

            // 若异步转录期间会议已被删除，立即中止落盘并清理 SSE 状态，防止写入孤儿 .md 文件
            MeetingRecord latestRecord = meetingRecordMapper.selectById(meetingId);
            MeetingMinutes latestMinutes = meetingMinutesMapper.selectById(minutes.getId());
            if (latestRecord == null || latestMinutes == null) {
                log.info("会议 {} 在异步转录期间已被删除，中止纪要落盘", meetingId);
                sseManager.clearMeeting(meetingId);
                return;
            }

            minutes.setTitle(latestRecord.getTitle());
            minutes.setContent(fullText);
            minutes.setSegmentsJson(objectMapper.writeValueAsString(segments));
            minutes.setSummaryMd(summaryMd);
            minutes.setTranscribeStatus(STATUS_COMPLETED);
            minutes.setErrorMsg(null);

            // 双重持久化：1) 写本地 .md 归档文件；2) 更新 MySQL meeting_minutes 表
            String relativeFilePath = persistLocalMinutesFile(latestRecord, minutes, segments);
            minutes.setFilePath(relativeFilePath);
            int updatedRows = meetingMinutesMapper.updateById(minutes);
            if (updatedRows == 0 || meetingRecordMapper.selectById(meetingId) == null) {
                try {
                    Files.deleteIfExists(storageConfig.resolveSafePath(relativeFilePath));
                } catch (IOException ignored) {
                }
                sseManager.clearMeeting(meetingId);
                log.info("会议 {} 在落盘并发窗口中被删除，已回滚清理本地纪要文件", meetingId);
                return;
            }

            log.info("会议纪要双重持久化完成: meetingId={}, engine={}, segments={}, file={}",
                    meetingId, transcription.getEngineUsed(), segments.size(), relativeFilePath);

            sseManager.publish(meetingId, "COMPLETED", "已完成", 100, STATUS_COMPLETED,
                    "会议纪要已生成并同步落盘至数据库与本地归档文件");
        } catch (Exception ex) {
            if (meetingRecordMapper.selectById(meetingId) == null) {
                sseManager.clearMeeting(meetingId);
                log.info("会议 {} 已被删除，忽略已中止的转录异常", meetingId);
                return;
            }
            String errMsg = ex.getMessage() != null ? ex.getMessage() : "Whisper 转录过程发生未知异常";
            if (errMsg.length() > 950) {
                errMsg = errMsg.substring(0, 950);
            }
            minutes.setTranscribeStatus(STATUS_FAILED);
            minutes.setErrorMsg(errMsg);
            meetingMinutesMapper.updateById(minutes);

            log.warn("会议 {} 转录流水线失败: {}", meetingId, errMsg);
            sseManager.publish(meetingId, "FAILED", "转录失败", 100, STATUS_FAILED, errMsg);
        } finally {
            runningMeetings.remove(meetingId);
        }
    }

    public List<TranscriptSegment> parseSegmentsJson(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            log.warn("解析 segments_json 失败: {}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    private MeetingMinutes getOrInitMinutes(MeetingRecord record) {
        MeetingMinutes existing = meetingMinutesMapper.selectOne(
                new LambdaQueryWrapper<MeetingMinutes>().eq(MeetingMinutes::getMeetingId, record.getId())
        );
        if (existing != null) {
            return existing;
        }
        MeetingMinutes created = new MeetingMinutes();
        created.setMeetingId(record.getId());
        created.setUserId(record.getUserId());
        created.setTitle(record.getTitle());
        created.setTranscribeStatus(STATUS_PENDING);
        meetingMinutesMapper.insert(created);
        return created;
    }

    private TranscribeProgressVO buildSnapshotFromEntity(Long meetingId, MeetingMinutes minutes) {
        int status = minutes.getTranscribeStatus() != null ? minutes.getTranscribeStatus() : STATUS_PENDING;
        return switch (status) {
            case STATUS_TRANSCRIBING -> TranscribeProgressVO.builder()
                    .meetingId(meetingId)
                    .stage("TRANSCRIBING")
                    .stageLabel("Whisper 转写中")
                    .percent(50)
                    .transcribeStatus(STATUS_TRANSCRIBING)
                    .message("后台正在执行 Whisper 语音转写...")
                    .timestamp(LocalDateTime.now())
                    .build();
            case STATUS_COMPLETED -> TranscribeProgressVO.builder()
                    .meetingId(meetingId)
                    .stage("COMPLETED")
                    .stageLabel("已完成")
                    .percent(100)
                    .transcribeStatus(STATUS_COMPLETED)
                    .message("会议纪要已生成并归档")
                    .timestamp(LocalDateTime.now())
                    .build();
            case STATUS_FAILED -> TranscribeProgressVO.builder()
                    .meetingId(meetingId)
                    .stage("FAILED")
                    .stageLabel("转录失败")
                    .percent(100)
                    .transcribeStatus(STATUS_FAILED)
                    .message(minutes.getErrorMsg() != null ? minutes.getErrorMsg() : "转录失败，可点击重新转录")
                    .timestamp(LocalDateTime.now())
                    .build();
            default -> TranscribeProgressVO.builder()
                    .meetingId(meetingId)
                    .stage("PENDING")
                    .stageLabel("等待转录")
                    .percent(5)
                    .transcribeStatus(STATUS_PENDING)
                    .message("等待启动 Whisper 语音转写流水线...")
                    .timestamp(LocalDateTime.now())
                    .build();
        };
    }

    public MinutesDetailVO toDetailVO(MeetingRecord record, MeetingMinutes minutes) {
        boolean hasVideo = record != null && record.getVideoPath() != null && !record.getVideoPath().isBlank()
                && Files.exists(storageConfig.resolveSafePath(record.getVideoPath()));
        boolean hasAudio = record != null && record.getAudioPath() != null && !record.getAudioPath().isBlank()
                && Files.exists(storageConfig.resolveSafePath(record.getAudioPath()));

        return MinutesDetailVO.builder()
                .id(minutes.getId())
                .meetingId(minutes.getMeetingId())
                .title(minutes.getTitle())
                .content(minutes.getContent())
                .segments(parseSegmentsJson(minutes.getSegmentsJson()))
                .summaryMd(minutes.getSummaryMd())
                .filePath(minutes.getFilePath())
                .transcribeStatus(minutes.getTranscribeStatus())
                .transcribeStatusLabel(statusLabel(minutes.getTranscribeStatus()))
                .errorMsg(minutes.getErrorMsg())
                .hasVideo(hasVideo)
                .hasAudio(hasAudio)
                .actualDurationSec(record != null ? record.getActualDurationSec() : 0)
                .meetingStartTime(record != null ? record.getStartTime() : minutes.getCreateTime())
                .createTime(minutes.getCreateTime())
                .updateTime(minutes.getUpdateTime())
                .build();
    }

    private MinutesListItemVO toListItemVO(MeetingMinutes m, MeetingRecord record) {
        String source = (m.getContent() != null && !m.getContent().isBlank())
                ? m.getContent()
                : (m.getSummaryMd() != null ? m.getSummaryMd().replace("#", "").trim() : "");
        String snippet = source.length() > 120 ? source.substring(0, 120) + "…" : source;
        boolean hasVideo = record != null && record.getVideoPath() != null && !record.getVideoPath().isBlank()
                && Files.exists(storageConfig.resolveSafePath(record.getVideoPath()));

        return MinutesListItemVO.builder()
                .id(m.getId())
                .meetingId(m.getMeetingId())
                .title(m.getTitle())
                .snippet(snippet)
                .matchCount(0)
                .transcribeStatus(m.getTranscribeStatus())
                .transcribeStatusLabel(statusLabel(m.getTranscribeStatus()))
                .errorMsg(m.getErrorMsg())
                .filePath(m.getFilePath())
                .hasVideo(hasVideo)
                .actualDurationSec(record != null ? record.getActualDurationSec() : 0)
                .meetingStartTime(record != null ? record.getStartTime() : m.getCreateTime())
                .createTime(m.getCreateTime())
                .updateTime(m.getUpdateTime())
                .build();
    }

    public String statusLabel(Integer status) {
        if (status == null) return "待转录";
        return switch (status) {
            case STATUS_PENDING -> "待转录";
            case STATUS_TRANSCRIBING -> "转录中";
            case STATUS_COMPLETED -> "Whisper 已解析";
            case STATUS_FAILED -> "转录失败";
            default -> "未知";
        };
    }

    private String buildMarkdownDocument(
            String title,
            LocalDateTime startTime,
            String summaryMd,
            String content,
            List<TranscriptSegment> segments
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(title).append("\n\n");
        sb.append("- **会议时间**：")
                .append(startTime != null ? startTime.format(DISPLAY_DT) : LocalDateTime.now().format(DISPLAY_DT))
                .append('\n');
        sb.append("- **归档系统**：PulseMeet AI 智能会议与纪要管理系统\n\n");
        sb.append("---\n\n");
        if (summaryMd != null && !summaryMd.isBlank()) {
            sb.append(summaryMd.trim()).append("\n\n---\n\n");
        }
        sb.append("## 完整转录逐字稿（含时间戳）\n\n");
        if (segments != null && !segments.isEmpty()) {
            for (TranscriptSegment seg : segments) {
                sb.append("- **[").append(seg.formatStartTimestamp()).append("]** ")
                        .append(seg.getText()).append('\n');
            }
        } else if (content != null && !content.isBlank()) {
            sb.append(content.trim()).append('\n');
        } else {
            sb.append("（暂无转录正文内容）\n");
        }
        return sb.toString();
    }

    private String buildPlainTextDocument(
            String title,
            LocalDateTime startTime,
            String summaryMd,
            String content,
            List<TranscriptSegment> segments
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("会议标题：").append(title).append('\n');
        sb.append("会议时间：")
                .append(startTime != null ? startTime.format(DISPLAY_DT) : LocalDateTime.now().format(DISPLAY_DT))
                .append("\n========================================\n\n");
        if (summaryMd != null && !summaryMd.isBlank()) {
            sb.append("【结构化摘要】\n")
                    .append(summaryMd.replace("## ", "").replace("**", "").trim())
                    .append("\n\n----------------------------------------\n\n");
        }
        sb.append("【完整转录逐字稿】\n");
        if (segments != null && !segments.isEmpty()) {
            for (TranscriptSegment seg : segments) {
                sb.append('[').append(seg.formatStartTimestamp()).append("] ")
                        .append(seg.getText()).append('\n');
            }
        } else if (content != null && !content.isBlank()) {
            sb.append(content.trim()).append('\n');
        }
        return sb.toString();
    }
}
