package com.pulsemeet.controller;

import com.pulsemeet.common.Result;
import com.pulsemeet.dto.JoinMeetingRoomRequest;
import com.pulsemeet.service.MeetingRoomService;
import com.pulsemeet.vo.MeetingRoomSessionVO;
import com.pulsemeet.vo.PublicMeetingRoomInfoVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Tag(name = "在线实时会议室（公共链接免登录入会）")
@RestController
@RequestMapping("/api/public/meeting-rooms")
@RequiredArgsConstructor
public class PublicMeetingRoomController {

    private final MeetingRoomService meetingRoomService;

    @Operation(summary = "按 9 位会议号查询会议公开摘要信息")
    @GetMapping("/{code}")
    public Result<PublicMeetingRoomInfoVO> getInfo(@PathVariable("code") String code) {
        return Result.ok(meetingRoomService.getPublicRoomInfo(code));
    }

    @Operation(summary = "输入昵称（与可选密码）免登录加入在线会议")
    @PostMapping("/{code}/join")
    public Result<MeetingRoomSessionVO> join(
            @PathVariable("code") String code,
            @Valid @RequestBody JoinMeetingRoomRequest req,
            HttpServletRequest httpRequest
    ) {
        return Result.ok("已加入会议", meetingRoomService.joinPublicRoom(code, req, httpRequest));
    }
}
