package com.pulsemeet.service;

import cn.hutool.crypto.digest.BCrypt;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.LiveKitProperties;
import com.pulsemeet.dto.JoinMeetingRoomRequest;
import com.pulsemeet.dto.OpenMeetingRoomRequest;
import com.pulsemeet.entity.MeetingRecord;
import com.pulsemeet.entity.MeetingRoom;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.event.MeetingCancelledEvent;
import com.pulsemeet.mapper.MeetingRecordMapper;
import com.pulsemeet.mapper.MeetingRoomMapper;
import com.pulsemeet.mapper.SysUserMapper;
import com.pulsemeet.vo.MeetingRoomSessionVO;
import com.pulsemeet.vo.PublicMeetingRoomInfoVO;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 在线实时会议房间生命周期管理、会议号签发与会控服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MeetingRoomService {

    public static final int ROOM_ACTIVE = 0;
    public static final int ROOM_ENDED = 1;
    public static final int ROOM_EXPIRED = 2;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final MeetingRoomMapper meetingRoomMapper;
    private final MeetingRecordMapper meetingRecordMapper;
    private final SysUserMapper sysUserMapper;
    private final MeetingService meetingService;
    private final LiveKitTokenService liveKitTokenService;
    private final LiveKitProperties liveKitProperties;

    @Transactional(rollbackFor = Exception.class)
    public MeetingRoomSessionVO openRoom(
            Long hostUserId,
            Long meetingId,
            OpenMeetingRoomRequest req,
            HttpServletRequest httpRequest
    ) {
        MeetingRecord record = meetingService.requireOwnedMeeting(hostUserId, meetingId);
        if (!Integer.valueOf(MeetingService.STATUS_ONGOING).equals(record.getMeetingStatus())) {
            throw new BusinessException(ErrorCode.MEETING_ROOM_ENDED, "当前会议已结束，无法开启在线房间");
        }

        SysUser host = sysUserMapper.selectById(hostUserId);
        String hostName = (host != null && host.getMemberName() != null && !host.getMemberName().isBlank())
                ? host.getMemberName()
                : "会议主持人";

        MeetingRoom room = meetingRoomMapper.selectOne(
                new LambdaQueryWrapper<MeetingRoom>().eq(MeetingRoom::getMeetingId, meetingId)
        );
        LocalDateTime now = LocalDateTime.now();

        if (room == null) {
            room = new MeetingRoom();
            room.setMeetingId(meetingId);
            room.setHostUserId(hostUserId);
            room.setRoomName("pm_" + meetingId + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
            room.setMeetingCode(generateUnique9DigitCode());
            if (req != null && req.getPassword() != null && !req.getPassword().isBlank()) {
                room.setPasswordHash(BCrypt.hashpw(req.getPassword().trim()));
            }
            boolean allowMic = req == null || req.getAllowParticipantMic() == null || req.getAllowParticipantMic();
            boolean allowCam = req == null || req.getAllowParticipantCamera() == null || req.getAllowParticipantCamera();
            room.setAllowParticipantMic(allowMic ? 1 : 0);
            room.setAllowParticipantCamera(allowCam ? 1 : 0);
            room.setRoomStatus(ROOM_ACTIVE);
            room.setStartedAt(now);
            room.setExpiresAt(now.plusSeconds(record.getPlannedDurationSec() + 60L));
            meetingRoomMapper.insert(room);
            log.info("已开启在线会议房间: meetingId={}, code={}, hostUserId={}", meetingId, room.getMeetingCode(), hostUserId);
        } else {
            if (room.getRoomStatus() != ROOM_ACTIVE || now.isAfter(room.getExpiresAt())) {
                throw new BusinessException(ErrorCode.MEETING_ROOM_ENDED, "该在线会议房间已关闭");
            }
        }

        long ttl = computeRemainingTtl(now, room.getExpiresAt());
        String hostIdentity = "host-" + hostUserId;
        String jwt = liveKitTokenService.createHostToken(room.getRoomName(), hostIdentity, hostName, ttl);
        ResolvedEndpoints endpoints = resolveEndpoints(httpRequest, room.getMeetingCode());

        return MeetingRoomSessionVO.builder()
                .meetingId(meetingId)
                .title(record.getTitle())
                .hostName(hostName)
                .meetingCode(room.getMeetingCode())
                .inviteUrl(endpoints.inviteUrl())
                .localInviteUrl(endpoints.localInviteUrl())
                .serverUrl(endpoints.livekitClientUrl())
                .roomName(room.getRoomName())
                .token(jwt)
                .identity(hostIdentity)
                .displayName(hostName)
                .role("HOST")
                .requiresPassword(room.getPasswordHash() != null && !room.getPasswordHash().isBlank())
                .allowParticipantMic(room.getAllowParticipantMic() == 1)
                .allowParticipantCamera(room.getAllowParticipantCamera() == 1)
                .expiresAt(room.getExpiresAt())
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public void closeRoom(Long hostUserId, Long meetingId) {
        meetingService.requireOwnedMeeting(hostUserId, meetingId);
        closeRoomByMeetingId(meetingId);
    }

    @EventListener
    public void onMeetingCancelled(MeetingCancelledEvent event) {
        if (event != null && event.getMeetingId() != null) {
            closeRoomByMeetingId(event.getMeetingId());
        }
    }

    private void closeRoomByMeetingId(Long meetingId) {
        MeetingRoom room = meetingRoomMapper.selectOne(
                new LambdaQueryWrapper<MeetingRoom>().eq(MeetingRoom::getMeetingId, meetingId)
        );
        if (room == null) {
            return;
        }
        if (room.getRoomStatus() == ROOM_ACTIVE) {
            room.setRoomStatus(ROOM_ENDED);
            room.setEndedAt(LocalDateTime.now());
            meetingRoomMapper.updateById(room);
        }
        liveKitTokenService.deleteRoomQuietly(room.getRoomName());
    }

    public PublicMeetingRoomInfoVO getPublicRoomInfo(String rawCode) {
        String code = normalizeCode(rawCode);
        MeetingRoom room = meetingRoomMapper.selectOne(
                new LambdaQueryWrapper<MeetingRoom>().eq(MeetingRoom::getMeetingCode, code)
        );
        if (room == null) {
            throw new BusinessException(ErrorCode.MEETING_ROOM_NOT_FOUND);
        }

        MeetingRecord record = meetingRecordMapper.selectById(room.getMeetingId());
        SysUser host = sysUserMapper.selectById(room.getHostUserId());
        String hostName = (host != null && host.getMemberName() != null) ? host.getMemberName() : "主持人";
        String status = resolvePublicStatus(room, record);

        return PublicMeetingRoomInfoVO.builder()
                .meetingCode(room.getMeetingCode())
                .title(record != null ? record.getTitle() : "PulseMeet 在线会议")
                .hostName(hostName)
                .status(status)
                .requiresPassword(room.getPasswordHash() != null && !room.getPasswordHash().isBlank())
                .allowParticipantMic(room.getAllowParticipantMic() == 1)
                .allowParticipantCamera(room.getAllowParticipantCamera() == 1)
                .startedAt(room.getStartedAt())
                .expiresAt(room.getExpiresAt())
                .build();
    }

    public MeetingRoomSessionVO joinPublicRoom(
            String rawCode,
            JoinMeetingRoomRequest req,
            HttpServletRequest httpRequest
    ) {
        String code = normalizeCode(rawCode);
        MeetingRoom room = meetingRoomMapper.selectOne(
                new LambdaQueryWrapper<MeetingRoom>().eq(MeetingRoom::getMeetingCode, code)
        );
        if (room == null) {
            throw new BusinessException(ErrorCode.MEETING_ROOM_NOT_FOUND);
        }

        MeetingRecord record = meetingRecordMapper.selectById(room.getMeetingId());
        String status = resolvePublicStatus(room, record);
        if ("ENDED".equals(status)) {
            throw new BusinessException(ErrorCode.MEETING_ROOM_ENDED);
        }
        if ("EXPIRED".equals(status)) {
            throw new BusinessException(ErrorCode.MEETING_ROOM_EXPIRED);
        }

        if (room.getPasswordHash() != null && !room.getPasswordHash().isBlank()) {
            String rawPwd = req.getPassword() == null ? "" : req.getPassword().trim();
            if (rawPwd.isEmpty() || !BCrypt.checkpw(rawPwd, room.getPasswordHash())) {
                throw new BusinessException(ErrorCode.MEETING_ROOM_PASSWORD_WRONG);
            }
        }

        SysUser host = sysUserMapper.selectById(room.getHostUserId());
        String hostName = (host != null && host.getMemberName() != null) ? host.getMemberName() : "主持人";

        String identity = "p-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String nickname = req.getNickname().trim();
        long ttl = computeRemainingTtl(LocalDateTime.now(), room.getExpiresAt());

        String jwt = liveKitTokenService.createParticipantToken(
                room.getRoomName(),
                identity,
                nickname,
                room.getAllowParticipantMic() == 1,
                room.getAllowParticipantCamera() == 1,
                ttl
        );
        ResolvedEndpoints endpoints = resolveEndpoints(httpRequest, room.getMeetingCode());

        return MeetingRoomSessionVO.builder()
                .meetingId(room.getMeetingId())
                .title(record != null ? record.getTitle() : "PulseMeet 在线会议")
                .hostName(hostName)
                .meetingCode(room.getMeetingCode())
                .inviteUrl(endpoints.inviteUrl())
                .localInviteUrl(endpoints.localInviteUrl())
                .serverUrl(endpoints.livekitClientUrl())
                .roomName(room.getRoomName())
                .token(jwt)
                .identity(identity)
                .displayName(nickname)
                .role("PARTICIPANT")
                .requiresPassword(room.getPasswordHash() != null && !room.getPasswordHash().isBlank())
                .allowParticipantMic(room.getAllowParticipantMic() == 1)
                .allowParticipantCamera(room.getAllowParticipantCamera() == 1)
                .expiresAt(room.getExpiresAt())
                .build();
    }

    public void muteParticipant(Long hostUserId, Long meetingId, String participantIdentity, String trackSid, boolean muted) {
        MeetingRoom room = requireActiveHostRoom(hostUserId, meetingId);
        if (participantIdentity.startsWith("host-")) {
            return;
        }
        liveKitTokenService.muteParticipantTrack(room.getRoomName(), participantIdentity, trackSid, muted);
    }

    public void kickParticipant(Long hostUserId, Long meetingId, String participantIdentity) {
        MeetingRoom room = requireActiveHostRoom(hostUserId, meetingId);
        if (participantIdentity.startsWith("host-")) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "不能将主持人移出会议");
        }
        liveKitTokenService.removeParticipant(room.getRoomName(), participantIdentity);
    }

    public void grantParticipantPublish(
            Long hostUserId,
            Long meetingId,
            String participantIdentity,
            boolean allowMic,
            boolean allowCamera
    ) {
        MeetingRoom room = requireActiveHostRoom(hostUserId, meetingId);
        if (participantIdentity.startsWith("host-")) {
            return;
        }
        liveKitTokenService.updateParticipantPublishPermission(room.getRoomName(), participantIdentity, allowMic, allowCamera);
    }

    /**
     * 每 30 秒自动扫描超时未结束的房间并解散（兜底主持人直接关闭浏览器标签页的场景）
     */
    @Scheduled(fixedDelay = 30_000L)
    public void cleanupExpiredRooms() {
        LocalDateTime now = LocalDateTime.now();
        List<MeetingRoom> expiredList = meetingRoomMapper.selectList(
                new LambdaQueryWrapper<MeetingRoom>()
                        .eq(MeetingRoom::getRoomStatus, ROOM_ACTIVE)
                        .lt(MeetingRoom::getExpiresAt, now)
        );
        for (MeetingRoom room : expiredList) {
            room.setRoomStatus(ROOM_EXPIRED);
            room.setEndedAt(now);
            meetingRoomMapper.updateById(room);
            liveKitTokenService.deleteRoomQuietly(room.getRoomName());
            log.info("已自动关闭超时在线会议室: meetingId={}, code={}", room.getMeetingId(), room.getMeetingCode());
        }
    }

    private MeetingRoom requireActiveHostRoom(Long hostUserId, Long meetingId) {
        meetingService.requireOwnedMeeting(hostUserId, meetingId);
        MeetingRoom room = meetingRoomMapper.selectOne(
                new LambdaQueryWrapper<MeetingRoom>().eq(MeetingRoom::getMeetingId, meetingId)
        );
        if (room == null || room.getRoomStatus() != ROOM_ACTIVE) {
            throw new BusinessException(ErrorCode.MEETING_ROOM_ENDED);
        }
        return room;
    }

    private String resolvePublicStatus(MeetingRoom room, MeetingRecord record) {
        if (record == null || !Integer.valueOf(MeetingService.STATUS_ONGOING).equals(record.getMeetingStatus())) {
            return "ENDED";
        }
        if (room.getRoomStatus() == ROOM_ENDED) {
            return "ENDED";
        }
        if (room.getRoomStatus() == ROOM_EXPIRED || LocalDateTime.now().isAfter(room.getExpiresAt())) {
            return "EXPIRED";
        }
        return "ACTIVE";
    }

    private long computeRemainingTtl(LocalDateTime now, LocalDateTime expiresAt) {
        long remainSec = Math.max(60L, Duration.between(now, expiresAt).getSeconds());
        return Math.min(liveKitProperties.getLivekit().getTokenTtlSeconds(), remainSec);
    }

    private String normalizeCode(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", "").trim();
    }

    private String generateUnique9DigitCode() {
        for (int attempt = 0; attempt < 15; attempt++) {
            int num = 100_000_000 + SECURE_RANDOM.nextInt(900_000_000);
            String code = String.valueOf(num);
            Long count = meetingRoomMapper.selectCount(
                    new LambdaQueryWrapper<MeetingRoom>().eq(MeetingRoom::getMeetingCode, code)
            );
            if (count == null || count == 0L) {
                return code;
            }
        }
        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "生成唯一会议号失败，请重试");
    }

    /**
     * 根据显式环境变量或请求 Origin + 本机局域网 IP 自动解析邀请链接和 LiveKit WS(S) 地址
     */
    private ResolvedEndpoints resolveEndpoints(HttpServletRequest request, String meetingCode) {
        String configuredBase = trimTrailingSlash(liveKitProperties.getPublicBaseUrl());
        String configuredWs = trimTrailingSlash(liveKitProperties.getLivekit().getClientUrl());

        URI originUri = extractOriginUri(request);
        String lanIp = detectPreferredLanIp();

        String baseUrl;
        if (!configuredBase.isBlank()) {
            baseUrl = configuredBase;
        } else if (originUri != null && "https".equalsIgnoreCase(originUri.getScheme())) {
            baseUrl = originUri.getScheme() + "://" + formatAuthority(originUri.getHost(), originUri.getPort());
        } else if (originUri != null && originUri.getHost() != null && !isLoopbackHost(originUri.getHost())) {
            int port = originUri.getPort() > 0 ? originUri.getPort() : 3000;
            baseUrl = "http://" + originUri.getHost() + (port == 80 ? "" : ":" + port);
        } else if (lanIp != null) {
            baseUrl = "http://" + lanIp + ":3000";
        } else {
            baseUrl = "http://localhost:3000";
        }

        String wsUrl;
        if (!configuredWs.isBlank()) {
            wsUrl = configuredWs;
        } else if (originUri != null && "https".equalsIgnoreCase(originUri.getScheme())) {
            wsUrl = "wss://" + formatAuthority(originUri.getHost(), originUri.getPort());
        } else if (originUri != null && originUri.getHost() != null && !isLoopbackHost(originUri.getHost())) {
            wsUrl = "ws://" + originUri.getHost() + ":7880";
        } else if (lanIp != null) {
            wsUrl = "ws://" + lanIp + ":7880";
        } else {
            wsUrl = "ws://localhost:7880";
        }

        return new ResolvedEndpoints(
                baseUrl + "/join/" + meetingCode,
                "http://localhost:3000/join/" + meetingCode,
                wsUrl
        );
    }

    private URI extractOriginUri(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            try {
                return URI.create(origin.trim());
            } catch (Exception ignored) {
            }
        }
        String referer = request.getHeader("Referer");
        if (referer != null && !referer.isBlank()) {
            try {
                return URI.create(referer.trim());
            } catch (Exception ignored) {
            }
        }
        String proto = request.getHeader("X-Forwarded-Proto");
        String host = request.getHeader("X-Forwarded-Host");
        if (proto != null && host != null && !host.isBlank()) {
            try {
                return URI.create(proto.trim() + "://" + host.trim());
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private boolean isLoopbackHost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return "localhost".equals(lower) || "127.0.0.1".equals(lower) || "::1".equals(lower);
    }

    private String formatAuthority(String host, int port) {
        return port > 0 ? host + ":" + port : host;
    }

    private String trimTrailingSlash(String val) {
        return val == null ? "" : val.trim().replaceAll("/+$", "");
    }

    private String detectPreferredLanIp() {
        String fallbackIp = null;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) {
                    continue;
                }
                String name = (nif.getName() + " " + nif.getDisplayName()).toLowerCase(Locale.ROOT);
                if (name.contains("vmware") || name.contains("virtualbox") || name.contains("vethernet")
                        || name.contains("hyper-v") || name.contains("wsl") || name.contains("loopback")
                        || name.contains("bluetooth")) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress() || addr.isLinkLocalAddress()) {
                        continue;
                    }
                    String ip = addr.getHostAddress();
                    if (name.contains("wlan") || name.contains("wi-fi") || name.contains("wireless")) {
                        return ip;
                    }
                    if (fallbackIp == null && addr.isSiteLocalAddress()) {
                        fallbackIp = ip;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallbackIp;
    }

    private record ResolvedEndpoints(String inviteUrl, String localInviteUrl, String livekitClientUrl) {
    }
}
