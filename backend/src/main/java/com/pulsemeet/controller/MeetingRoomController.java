package com.pulsemeet.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.pulsemeet.common.Result;
import com.pulsemeet.dto.GrantParticipantPublishRequest;
import com.pulsemeet.dto.MuteParticipantRequest;
import com.pulsemeet.dto.OpenMeetingRoomRequest;
import com.pulsemeet.service.MeetingRoomService;
import com.pulsemeet.vo.MeetingRoomSessionVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Tag(name = "在线实时会议室（主持人会控）")
@RestController
@RequestMapping("/api/meetings/{id}/room")
@RequiredArgsConstructor
public class MeetingRoomController {

    private final MeetingRoomService meetingRoomService;

    @Operation(summary = "开启在线会议房间并获取 9 位会议号、邀请链接与主持人 Token")
    @PostMapping("/open")
    public Result<MeetingRoomSessionVO> open(
            @PathVariable("id") Long meetingId,
            @Valid @RequestBody(required = false) OpenMeetingRoomRequest req,
            HttpServletRequest httpRequest
    ) {
        long uid = StpUtil.getLoginIdAsLong();
        return Result.ok("在线会议室已开启", meetingRoomService.openRoom(uid, meetingId, req, httpRequest));
    }

    @Operation(summary = "结束在线会议房间并通知全体参会人散会")
    @PostMapping("/close")
    public Result<Void> close(@PathVariable("id") Long meetingId) {
        meetingRoomService.closeRoom(StpUtil.getLoginIdAsLong(), meetingId);
        return Result.ok();
    }

    @Operation(summary = "主持人静音/取消静音指定参会人")
    @PostMapping("/participants/{identity}/mute")
    public Result<Void> muteParticipant(
            @PathVariable("id") Long meetingId,
            @PathVariable("identity") String identity,
            @Valid @RequestBody MuteParticipantRequest req
    ) {
        meetingRoomService.muteParticipant(
                StpUtil.getLoginIdAsLong(), meetingId, identity, req.getTrackSid(), req.isMuted()
        );
        return Result.ok();
    }

    @Operation(summary = "主持人调整指定参会人麦克风/摄像头发布权限")
    @PostMapping("/participants/{identity}/publish-permission")
    public Result<Void> updatePublishPermission(
            @PathVariable("id") Long meetingId,
            @PathVariable("identity") String identity,
            @Valid @RequestBody GrantParticipantPublishRequest req
    ) {
        meetingRoomService.grantParticipantPublish(
                StpUtil.getLoginIdAsLong(), meetingId, identity, req.isAllowMic(), req.isAllowCamera()
        );
        return Result.ok();
    }

    @Operation(summary = "主持人将指定参会人移出会议室")
    @PostMapping("/participants/{identity}/kick")
    public Result<Void> kickParticipant(
            @PathVariable("id") Long meetingId,
            @PathVariable("identity") String identity
    ) {
        meetingRoomService.kickParticipant(StpUtil.getLoginIdAsLong(), meetingId, identity);
        return Result.ok();
    }
}
