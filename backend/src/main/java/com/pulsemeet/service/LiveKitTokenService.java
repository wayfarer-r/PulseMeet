package com.pulsemeet.service;

import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.LiveKitProperties;
import io.livekit.server.*;
import livekit.LivekitModels;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import retrofit2.Response;

import java.util.ArrayList;
import java.util.List;

/**
 * LiveKit Token 签发与房间会控管理服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiveKitTokenService {

    private final LiveKitProperties properties;

    /**
     * 签发主持人 Token（拥有全部媒体发布权 + RoomAdmin 会控权限）
     */
    public String createHostToken(String roomName, String identity, String displayName, long ttlSeconds) {
        LiveKitProperties.LiveKitConfig cfg = properties.getLivekit();
        AccessToken token = new AccessToken(cfg.getApiKey(), cfg.getApiSecret());
        token.setIdentity(identity);
        token.setName(displayName);
        token.setMetadata("{\"role\":\"HOST\"}");
        token.setTtl(Math.max(60L, ttlSeconds) * 1000L);
        token.addGrants(
                new RoomJoin(true),
                new RoomName(roomName),
                new RoomAdmin(true),
                new CanPublish(true),
                new CanSubscribe(true),
                new CanPublishData(true)
        );
        return token.toJwt();
    }

    /**
     * 签发参会者 Token（可订阅画面音频、可发聊天与举手；按房间策略限制仅允许麦克风/摄像头发布，禁止抢占屏幕）
     */
    public String createParticipantToken(
            String roomName,
            String identity,
            String displayName,
            boolean allowMic,
            boolean allowCamera,
            long ttlSeconds
    ) {
        LiveKitProperties.LiveKitConfig cfg = properties.getLivekit();
        AccessToken token = new AccessToken(cfg.getApiKey(), cfg.getApiSecret());
        token.setIdentity(identity);
        token.setName(displayName);
        token.setMetadata("{\"role\":\"PARTICIPANT\"}");
        token.setTtl(Math.max(60L, ttlSeconds) * 1000L);

        List<String> allowedSources = new ArrayList<>();
        if (allowMic) {
            allowedSources.add("microphone");
        }
        if (allowCamera) {
            allowedSources.add("camera");
        }

        if (allowedSources.isEmpty()) {
            token.addGrants(
                    new RoomJoin(true),
                    new RoomName(roomName),
                    new CanPublish(false),
                    new CanSubscribe(true),
                    new CanPublishData(true)
            );
        } else {
            token.addGrants(
                    new RoomJoin(true),
                    new RoomName(roomName),
                    new CanPublish(true),
                    new CanPublishSources(allowedSources),
                    new CanSubscribe(true),
                    new CanPublishData(true)
            );
        }
        return token.toJwt();
    }

    /**
     * 解散 LiveKit 房间（踢出全部在线参会者）；失败仅打警告日志，绝不阻塞本地录制文件归档
     */
    public void deleteRoomQuietly(String roomName) {
        try {
            createRoomClient().deleteRoom(roomName).execute();
            log.info("已通知 LiveKit 解散会议房间: roomName={}", roomName);
        } catch (Exception ex) {
            log.warn("调用 LiveKit 删除房间异常（不影响本地归档）: roomName={}, err={}", roomName, ex.getMessage());
        }
    }

    /**
     * 主持人远程静音/解除静音参会者已发布的音轨
     */
    public void muteParticipantTrack(String roomName, String identity, String trackSid, boolean muted) {
        try {
            Response<LivekitModels.TrackInfo> resp = createRoomClient()
                    .mutePublishedTrack(roomName, identity, trackSid, muted)
                    .execute();
            if (!resp.isSuccessful()) {
                throw new BusinessException(ErrorCode.MEETING_ROOM_CONTROL_ERROR, "静音操作未生效，HTTP " + resp.code());
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("远程静音参会者失败: room={}, identity={}, err={}", roomName, identity, ex.getMessage());
            throw new BusinessException(ErrorCode.MEETING_ROOM_CONTROL_ERROR, "无法连接 LiveKit 服务执行静音操作");
        }
    }

    /**
     * 主持人将指定参会者移出会议室
     */
    public void removeParticipant(String roomName, String identity) {
        try {
            var resp = createRoomClient().removeParticipant(roomName, identity).execute();
            if (!resp.isSuccessful()) {
                throw new BusinessException(ErrorCode.MEETING_ROOM_CONTROL_ERROR, "移出参会者失败，HTTP " + resp.code());
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("移出参会者失败: room={}, identity={}, err={}", roomName, identity, ex.getMessage());
            throw new BusinessException(ErrorCode.MEETING_ROOM_CONTROL_ERROR, "无法连接 LiveKit 服务移出参会者");
        }
    }

    /**
     * 主持人动态调整参会者发布权限（例如在全员禁麦模式下，批准举手参会者开麦发言）
     */
    public void updateParticipantPublishPermission(
            String roomName,
            String identity,
            boolean allowMic,
            boolean allowCamera
    ) {
        try {
            LivekitModels.ParticipantPermission.Builder permBuilder = LivekitModels.ParticipantPermission.newBuilder()
                    .setCanSubscribe(true)
                    .setCanPublishData(true)
                    .setCanPublish(allowMic || allowCamera);
            if (allowMic) {
                permBuilder.addCanPublishSources(LivekitModels.TrackSource.MICROPHONE);
            }
            if (allowCamera) {
                permBuilder.addCanPublishSources(LivekitModels.TrackSource.CAMERA);
            }

            Response<LivekitModels.ParticipantInfo> resp = createRoomClient()
                    .updateParticipant(roomName, identity, null, null, permBuilder.build())
                    .execute();
            if (!resp.isSuccessful()) {
                throw new BusinessException(ErrorCode.MEETING_ROOM_CONTROL_ERROR, "更新发言权限失败，HTTP " + resp.code());
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("更新参会者发布权限失败: room={}, identity={}, err={}", roomName, identity, ex.getMessage());
            throw new BusinessException(ErrorCode.MEETING_ROOM_CONTROL_ERROR, "无法连接 LiveKit 服务更新权限");
        }
    }

    private RoomServiceClient createRoomClient() {
        LiveKitProperties.LiveKitConfig cfg = properties.getLivekit();
        return LiveKitAPI.createClient(cfg.getApiUrl(), cfg.getApiKey(), cfg.getApiSecret()).getRoom();
    }
}
