package com.pulsemeet.sse;

import com.pulsemeet.vo.TranscribeProgressVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SSE 实时进度推送管理器
 * <p>
 * 负责维护 meetingId -> SseEmitter 订阅列表，并在连接建立时自动补发最新状态快照，
 * 避免前端晚连错过异步转录进度事件；连接超时或断线自动清理防内存泄漏。
 * </p>
 */
@Slf4j
@Component
public class MinutesProgressSseManager {

    private static final long SSE_TIMEOUT_MS = 10 * 60 * 1000L;

    private final Map<Long, CopyOnWriteArrayList<SseEmitter>> emittersByMeeting = new ConcurrentHashMap<>();
    private final Map<Long, TranscribeProgressVO> latestSnapshots = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Long meetingId, TranscribeProgressVO initialSnapshot) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emittersByMeeting.computeIfAbsent(meetingId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> removeEmitter(meetingId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        // 优先推送内存中的最新实时进度，若无则推送数据库快照
        TranscribeProgressVO snapshot = latestSnapshots.getOrDefault(meetingId, initialSnapshot);
        if (snapshot != null) {
            sendSingle(meetingId, emitter, snapshot);
            if (isTerminalStatus(snapshot.getTranscribeStatus())) {
                emitter.complete();
            }
        }
        return emitter;
    }

    public void publish(Long meetingId, String stage, String stageLabel, int percent, int transcribeStatus, String message) {
        TranscribeProgressVO event = TranscribeProgressVO.builder()
                .meetingId(meetingId)
                .stage(stage)
                .stageLabel(stageLabel)
                .percent(Math.max(0, Math.min(100, percent)))
                .transcribeStatus(transcribeStatus)
                .message(message)
                .timestamp(LocalDateTime.now())
                .build();

        latestSnapshots.put(meetingId, event);

        List<SseEmitter> emitters = emittersByMeeting.get(meetingId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }

        for (SseEmitter emitter : emitters) {
            boolean sent = sendSingle(meetingId, emitter, event);
            if (sent && isTerminalStatus(transcribeStatus)) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
                removeEmitter(meetingId, emitter);
            }
        }
    }

    public TranscribeProgressVO getLatestSnapshot(Long meetingId) {
        return latestSnapshots.get(meetingId);
    }

    public void clearMeeting(Long meetingId) {
        if (meetingId == null) {
            return;
        }
        latestSnapshots.remove(meetingId);
        CopyOnWriteArrayList<SseEmitter> emitters = emittersByMeeting.remove(meetingId);
        if (emitters != null) {
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private boolean sendSingle(Long meetingId, SseEmitter emitter, TranscribeProgressVO payload) {
        try {
            emitter.send(SseEmitter.event()
                    .name("progress")
                    .data(payload, MediaType.APPLICATION_JSON));
            return true;
        } catch (IOException | IllegalStateException ex) {
            log.debug("SSE 推送失败并清理失效连接: meetingId={}, reason={}", meetingId, ex.getMessage());
            removeEmitter(meetingId, emitter);
            return false;
        }
    }

    private void removeEmitter(Long meetingId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByMeeting.get(meetingId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emittersByMeeting.remove(meetingId);
            }
        }
    }

    private boolean isTerminalStatus(int transcribeStatus) {
        return transcribeStatus == 2 || transcribeStatus == 3;
    }
}
