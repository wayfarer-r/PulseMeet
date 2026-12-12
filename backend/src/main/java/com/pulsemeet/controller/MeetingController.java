package com.pulsemeet.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.pulsemeet.common.Result;
import com.pulsemeet.dto.StartMeetingRequest;
import com.pulsemeet.service.MeetingService;
import com.pulsemeet.vo.MeetingVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

@Tag(name = "会议室与 FFmpeg 音视频归档")
@RestController
@RequestMapping("/api/meetings")
@RequiredArgsConstructor
public class MeetingController {

    private static final long MAX_VIDEO_CHUNK_BYTES = 2L * 1024 * 1024;

    private final MeetingService meetingService;

    @Operation(summary = "发起新会议并校验时长上限")
    @PostMapping("/start")
    public Result<MeetingVO> start(@Valid @RequestBody StartMeetingRequest req) {
        long uid = StpUtil.getLoginIdAsLong();
        return Result.ok("会议已创建", meetingService.startMeeting(uid, req));
    }

    @Operation(summary = "结束会议并上传录制流（FFmpeg 封装 MP4 + 抽离 WAV）")
    @PostMapping(value = "/{id}/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<MeetingVO> uploadRecording(
            @PathVariable("id") Long meetingId,
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "actualDurationSec", required = false) Integer actualDurationSec
    ) {
        long uid = StpUtil.getLoginIdAsLong();
        MeetingVO vo = meetingService.uploadAndFinishMeeting(uid, meetingId, file, actualDurationSec);
        return Result.ok("会议视频与音频已由 FFmpeg 自动归档", vo);
    }

    @Operation(summary = "取消未保存的进行中会议")
    @PostMapping("/{id}/cancel")
    public Result<Void> cancel(@PathVariable("id") Long meetingId) {
        meetingService.cancelMeeting(StpUtil.getLoginIdAsLong(), meetingId);
        return Result.ok();
    }

    @Operation(summary = "查询当前用户的会议录制列表")
    @GetMapping
    public Result<List<MeetingVO>> list() {
        return Result.ok(meetingService.listUserMeetings(StpUtil.getLoginIdAsLong()));
    }

    @Operation(summary = "查询单场会议详情")
    @GetMapping("/{id}")
    public Result<MeetingVO> detail(@PathVariable("id") Long meetingId) {
        return Result.ok(meetingService.getMeetingDetail(StpUtil.getLoginIdAsLong(), meetingId));
    }

    @Operation(summary = "删除会议记录及其本地归档文件")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long meetingId) {
        meetingService.deleteMeeting(StpUtil.getLoginIdAsLong(), meetingId);
        return Result.ok();
    }

    @Operation(summary = "支持 HTTP 206 Range 分片的 MP4 视频流回放接口")
    @GetMapping("/{id}/video")
    public ResponseEntity<ResourceRegion> streamVideo(
            @PathVariable("id") Long meetingId,
            @RequestHeader HttpHeaders headers
    ) throws IOException {
        long uid = StpUtil.getLoginIdAsLong();
        Path videoPath = meetingService.resolveVideoFile(uid, meetingId);
        Resource videoResource = new FileSystemResource(videoPath);
        long contentLength = videoResource.contentLength();

        ResourceRegion region = buildResourceRegion(videoResource, contentLength, headers.getRange());
        HttpStatus status = headers.getRange().isEmpty() ? HttpStatus.OK : HttpStatus.PARTIAL_CONTENT;

        return ResponseEntity.status(status)
                .contentType(MediaType.parseMediaType("video/mp4"))
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .body(region);
    }

    @Operation(summary = "下载/试听 FFmpeg 抽离的 16kHz 单声道 WAV 音频")
    @GetMapping("/{id}/audio")
    public ResponseEntity<Resource> downloadAudio(@PathVariable("id") Long meetingId) {
        long uid = StpUtil.getLoginIdAsLong();
        Path audioPath = meetingService.resolveAudioFile(uid, meetingId);
        Resource resource = new FileSystemResource(audioPath);

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(audioPath.getFileName().toString(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("audio/wav"))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(resource);
    }

    private ResourceRegion buildResourceRegion(Resource resource, long contentLength, List<HttpRange> ranges) {
        if (ranges == null || ranges.isEmpty()) {
            return new ResourceRegion(resource, 0, contentLength);
        }
        HttpRange first = ranges.get(0);
        long start = first.getRangeStart(contentLength);
        long end = first.getRangeEnd(contentLength);
        long rangeLength = Math.min(MAX_VIDEO_CHUNK_BYTES, end - start + 1);
        return new ResourceRegion(resource, start, rangeLength);
    }
}
