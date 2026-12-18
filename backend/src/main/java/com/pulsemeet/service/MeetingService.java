package com.pulsemeet.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.StorageConfig;
import com.pulsemeet.dto.StartMeetingRequest;
import com.pulsemeet.engine.FFmpegService;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.event.MeetingCancelledEvent;
import com.pulsemeet.event.MeetingMediaReadyEvent;
import com.pulsemeet.mapper.MeetingMinutesMapper;
import com.pulsemeet.mapper.MeetingRecordMapper;
import com.pulsemeet.sse.MinutesProgressSseManager;
import com.pulsemeet.vo.MeetingVO;
import com.pulsemeet.vo.UserProfileVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 会议录制生命周期与媒体归档核心业务服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MeetingService {

    public static final int STATUS_ONGOING = 0;
    public static final int STATUS_PROCESSING = 1;
    public static final int STATUS_COMPLETED = 2;
    public static final int STATUS_FAILED = 3;

    private final MeetingRecordMapper meetingRecordMapper;
    private final MeetingMinutesMapper meetingMinutesMapper;
    private final AuthService authService;
    private final FFmpegService ffmpegService;
    private final StorageConfig storageConfig;
    private final ApplicationEventPublisher eventPublisher;
    private final MinutesProgressSseManager sseManager;

    public MeetingVO startMeeting(Long userId, StartMeetingRequest request) {
        UserProfileVO profile = authService.getCurrentUserProfile(userId);
        int maxAllowed = profile.getMaxMeetingDurationSec();
        if (request.getPlannedDurationSec() > maxAllowed) {
            int maxMin = maxAllowed / 60;
            String tip = profile.getUserType() == 1
                    ? "单次会议时长上限为 " + maxMin + " 分钟"
                    : "普通用户单次会议上限为 " + maxMin + " 分钟，开通会员可解锁最长 60 分钟";
            throw new BusinessException(ErrorCode.MEETING_DURATION_EXCEEDED, tip);
        }

        MeetingRecord record = new MeetingRecord();
        record.setUserId(userId);
        record.setTitle(request.getTitle().trim());
        record.setPlannedDurationSec(request.getPlannedDurationSec());
        record.setActualDurationSec(0);
        record.setMeetingStatus(STATUS_ONGOING);
        record.setStartTime(LocalDateTime.now());
        meetingRecordMapper.insert(record);

        log.info("用户发起新会议: meetingId={}, userId={}, title={}, planned={}s",
                record.getId(), userId, record.getTitle(), record.getPlannedDurationSec());
        return toMeetingVO(record, null);
    }

    /**
     * 结束会议并上传前端录制的 WebM 音视频流 -> FFmpeg 封装 MP4 & 抽离 16kHz WAV -> 持久化并发布媒体就绪事件
     */
    public MeetingVO uploadAndFinishMeeting(Long userId, Long meetingId, MultipartFile file, Integer actualDurationSec) {
        MeetingRecord record = requireOwnedMeeting(userId, meetingId);
        if (!Integer.valueOf(STATUS_ONGOING).equals(record.getMeetingStatus())) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "当前会议已结束或已取消，无法重复上传归档");
        }
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "未接收到有效的会议录制文件");
        }

        LocalDateTime endTime = LocalDateTime.now();
        int effectiveDuration = (actualDurationSec != null && actualDurationSec > 0)
                ? actualDurationSec
                : (int) Math.max(1L, Duration.between(record.getStartTime(), endTime).getSeconds());

        int transitioned = meetingRecordMapper.update(null, new LambdaUpdateWrapper<MeetingRecord>()
                .eq(MeetingRecord::getId, meetingId)
                .eq(MeetingRecord::getMeetingStatus, STATUS_ONGOING)
                .set(MeetingRecord::getMeetingStatus, STATUS_PROCESSING)
                .set(MeetingRecord::getEndTime, endTime)
                .set(MeetingRecord::getActualDurationSec, effectiveDuration));
        if (transitioned == 0) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "当前会议已结束或已取消，无法重复上传归档");
        }
        record.setMeetingStatus(STATUS_PROCESSING);
        record.setEndTime(endTime);
        record.setActualDurationSec(effectiveDuration);

        String tempName = "upload_" + meetingId + "_" + UUID.randomUUID().toString().replace("-", "") + ".webm";
        Path tempFile = storageConfig.getTempDir().resolve(tempName);

        try {
            file.transferTo(tempFile.toFile());
            FFmpegService.ProcessedMedia processed = ffmpegService.processUploadedRecording(tempFile, meetingId);

            record.setVideoPath(processed.getVideoRelativePath());
            record.setAudioPath(processed.getAudioRelativePath());
            record.setMeetingStatus(STATUS_COMPLETED);
            meetingRecordMapper.updateById(record);

            MeetingMinutes minutes = initPendingMinutes(record);

            // 发布媒体就绪事件（阶段 4 的异步 Whisper 监听器将自动订阅处理）
            eventPublisher.publishEvent(new MeetingMediaReadyEvent(
                    this,
                    record.getId(),
                    record.getUserId(),
                    record.getTitle(),
                    record.getVideoPath(),
                    record.getAudioPath()
            ));

            log.info("会议音视频归档完成并发布就绪事件: meetingId={}, mp4={}, wav={}",
                    meetingId, record.getVideoPath(), record.getAudioPath());
            return toMeetingVO(record, minutes);
        } catch (BusinessException ex) {
            markMeetingFailed(record);
            throw ex;
        } catch (Exception ex) {
            markMeetingFailed(record);
            log.error("会议录制保存与 FFmpeg 处理异常: meetingId={}", meetingId, ex);
            throw new BusinessException(ErrorCode.MEDIA_PROCESS_ERROR, "保存录制文件失败: " + ex.getMessage());
        } finally {
            deleteQuietly(tempFile);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelMeeting(Long userId, Long meetingId) {
        MeetingRecord record = requireOwnedMeeting(userId, meetingId);
        if (record.getMeetingStatus() != null && record.getMeetingStatus() == STATUS_ONGOING) {
            record.setMeetingStatus(STATUS_FAILED);
            record.setEndTime(LocalDateTime.now());
            meetingRecordMapper.updateById(record);
            eventPublisher.publishEvent(new MeetingCancelledEvent(this, meetingId));
        }
    }

    public List<MeetingVO> listUserMeetings(Long userId) {
        List<MeetingRecord> records = meetingRecordMapper.selectList(
                new LambdaQueryWrapper<MeetingRecord>()
                        .eq(MeetingRecord::getUserId, userId)
                        .orderByDesc(MeetingRecord::getCreateTime)
                        .orderByDesc(MeetingRecord::getId)
                        .last("LIMIT 100")
        );
        if (records.isEmpty()) {
            return List.of();
        }

        List<Long> meetingIds = records.stream().map(MeetingRecord::getId).toList();
        Map<Long, MeetingMinutes> minutesMap = meetingMinutesMapper.selectList(
                new LambdaQueryWrapper<MeetingMinutes>().in(MeetingMinutes::getMeetingId, meetingIds)
        ).stream().collect(Collectors.toMap(MeetingMinutes::getMeetingId, m -> m, (a, b) -> a));

        return records.stream()
                .map(rec -> toMeetingVO(rec, minutesMap.get(rec.getId())))
                .toList();
    }

    public MeetingVO getMeetingDetail(Long userId, Long meetingId) {
        MeetingRecord record = requireOwnedMeeting(userId, meetingId);
        MeetingMinutes minutes = meetingMinutesMapper.selectOne(
                new LambdaQueryWrapper<MeetingMinutes>().eq(MeetingMinutes::getMeetingId, meetingId)
        );
        return toMeetingVO(record, minutes);
    }

    public Path resolveVideoFile(Long userId, Long meetingId) {
        MeetingRecord record = requireOwnedMeeting(userId, meetingId);
        if (record.getVideoPath() == null || record.getVideoPath().isBlank()) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "该会议尚未生成 MP4 视频文件");
        }
        Path path = storageConfig.resolveSafePath(record.getVideoPath());
        if (!Files.exists(path)) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "本地 MP4 视频文件已丢失");
        }
        return path;
    }

    public Path resolveAudioFile(Long userId, Long meetingId) {
        MeetingRecord record = requireOwnedMeeting(userId, meetingId);
        if (record.getAudioPath() == null || record.getAudioPath().isBlank()) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "该会议尚未抽离 WAV 音频文件");
        }
        Path path = storageConfig.resolveSafePath(record.getAudioPath());
        if (!Files.exists(path)) {
            throw new BusinessException(ErrorCode.MEDIA_FILE_MISSING, "本地 WAV 音频文件已丢失");
        }
        return path;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteMeeting(Long userId, Long meetingId) {
        MeetingRecord record = requireOwnedMeeting(userId, meetingId);
        MeetingMinutes minutes = meetingMinutesMapper.selectOne(
                new LambdaQueryWrapper<MeetingMinutes>().eq(MeetingMinutes::getMeetingId, meetingId)
        );
        meetingRecordMapper.deleteById(meetingId);

        if (record.getVideoPath() != null && !record.getVideoPath().isBlank()) {
            deleteQuietly(storageConfig.resolveSafePath(record.getVideoPath()));
        }
        if (record.getAudioPath() != null && !record.getAudioPath().isBlank()) {
            deleteQuietly(storageConfig.resolveSafePath(record.getAudioPath()));
        }
        if (minutes != null && minutes.getFilePath() != null && !minutes.getFilePath().isBlank()) {
            deleteQuietly(storageConfig.resolveSafePath(minutes.getFilePath()));
        }
        deleteMatchingMinutesFiles(meetingId);
        sseManager.clearMeeting(meetingId);
        log.info("已删除会议记录及相关本地归档文件: meetingId={}, userId={}", meetingId, userId);
    }

    private void deleteMatchingMinutesFiles(Long meetingId) {
        Path minutesDir = storageConfig.getMinutesDir();
        if (!Files.isDirectory(minutesDir)) {
            return;
        }
        String prefix = "minutes_" + meetingId + "_";
        try (var stream = Files.list(minutesDir)) {
            stream.filter(p -> p.getFileName().toString().startsWith(prefix))
                    .forEach(this::deleteQuietly);
        } catch (IOException ex) {
            log.debug("清理会议 {} 关联纪要目录文件失败: {}", meetingId, ex.getMessage());
        }
    }

    public MeetingRecord requireOwnedMeeting(Long userId, Long meetingId) {
        MeetingRecord record = meetingRecordMapper.selectById(meetingId);
        if (record == null) {
            throw new BusinessException(ErrorCode.MEETING_NOT_FOUND);
        }
        if (!record.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问他人的会议记录");
        }
        return record;
    }

    private MeetingMinutes initPendingMinutes(MeetingRecord record) {
        MeetingMinutes existing = meetingMinutesMapper.selectOne(
                new LambdaQueryWrapper<MeetingMinutes>().eq(MeetingMinutes::getMeetingId, record.getId())
        );
        if (existing != null) {
            existing.setTitle(record.getTitle());
            existing.setTranscribeStatus(0);
            existing.setErrorMsg(null);
            meetingMinutesMapper.updateById(existing);
            return existing;
        }
        MeetingMinutes minutes = new MeetingMinutes();
        minutes.setMeetingId(record.getId());
        minutes.setUserId(record.getUserId());
        minutes.setTitle(record.getTitle());
        minutes.setTranscribeStatus(0);
        meetingMinutesMapper.insert(minutes);
        return minutes;
    }

    private void markMeetingFailed(MeetingRecord record) {
        record.setMeetingStatus(STATUS_FAILED);
        meetingRecordMapper.updateById(record);
    }

    private void deleteQuietly(Path path) {
        if (path == null) return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.debug("清理临时/归档文件失败 {}: {}", path, ex.getMessage());
        }
    }

    private MeetingVO toMeetingVO(MeetingRecord rec, MeetingMinutes minutes) {
        Long videoSize = null;
        boolean hasVideo = false;
        if (rec.getVideoPath() != null && !rec.getVideoPath().isBlank()) {
            Path vp = storageConfig.resolveSafePath(rec.getVideoPath());
            if (Files.exists(vp)) {
                hasVideo = true;
                try {
                    videoSize = Files.size(vp);
                } catch (IOException ignored) {
                    videoSize = null;
                }
            }
        }
        boolean hasAudio = false;
        if (rec.getAudioPath() != null && !rec.getAudioPath().isBlank()) {
            hasAudio = Files.exists(storageConfig.resolveSafePath(rec.getAudioPath()));
        }

        Integer tStatus = minutes != null ? minutes.getTranscribeStatus() : null;
        return MeetingVO.builder()
                .id(rec.getId())
                .title(rec.getTitle())
                .plannedDurationSec(rec.getPlannedDurationSec())
                .actualDurationSec(rec.getActualDurationSec())
                .videoPath(rec.getVideoPath())
                .audioPath(rec.getAudioPath())
                .hasVideo(hasVideo)
                .hasAudio(hasAudio)
                .videoFileSize(videoSize)
                .meetingStatus(rec.getMeetingStatus())
                .meetingStatusLabel(meetingStatusText(rec.getMeetingStatus()))
                .transcribeStatus(tStatus)
                .transcribeStatusLabel(transcribeStatusText(tStatus))
                .startTime(rec.getStartTime())
                .endTime(rec.getEndTime())
                .createTime(rec.getCreateTime())
                .build();
    }

    private String meetingStatusText(Integer status) {
        if (status == null) return "未知";
        return switch (status) {
            case STATUS_ONGOING -> "进行中";
            case STATUS_PROCESSING -> "转码处理中";
            case STATUS_COMPLETED -> "已归档";
            case STATUS_FAILED -> "异常/已取消";
            default -> "未知";
        };
    }

    private String transcribeStatusText(Integer status) {
        if (status == null) return "未转录";
        return switch (status) {
            case 0 -> "待转录";
            case 1 -> "转录中";
            case 2 -> "纪要已完成";
            case 3 -> "转录失败";
            default -> "未转录";
        };
    }
}
