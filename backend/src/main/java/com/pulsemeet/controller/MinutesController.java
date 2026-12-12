package com.pulsemeet.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.pulsemeet.common.Result;
import com.pulsemeet.dto.UpdateMinutesRequest;
import com.pulsemeet.service.MinutesPipelineService;
import com.pulsemeet.service.MinutesSearchService;
import com.pulsemeet.vo.MinutesDetailVO;
import com.pulsemeet.vo.MinutesListItemVO;
import com.pulsemeet.vo.MinutesSearchResultVO;
import com.pulsemeet.vo.TranscribeProgressVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

@Tag(name = "AI 会议纪要、全文检索与 SSE 进度")
@RestController
@RequestMapping("/api/minutes")
@RequiredArgsConstructor
public class MinutesController {

    private final MinutesPipelineService minutesPipelineService;
    private final MinutesSearchService minutesSearchService;

    @Operation(summary = "关键字全文检索（MySQL ngram + LIKE 兜底）与日期/状态筛选")
    @GetMapping("/search")
    public Result<MinutesSearchResultVO> search(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "startDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(value = "status", required = false) Integer status
    ) {
        long uid = StpUtil.getLoginIdAsLong();
        return Result.ok(minutesSearchService.search(uid, keyword, startDate, endDate, status));
    }

    @Operation(summary = "在线编辑并保存会议纪要（同步更新 MySQL 与本地归档文件）")
    @PutMapping("/{meetingId}")
    public Result<MinutesDetailVO> update(
            @PathVariable Long meetingId,
            @Valid @RequestBody UpdateMinutesRequest req
    ) {
        long uid = StpUtil.getLoginIdAsLong();
        return Result.ok("纪要已保存并同步本地归档文件", minutesSearchService.updateMinutes(uid, meetingId, req));
    }

    @Operation(summary = "查询当前用户的会议纪要列表")
    @GetMapping
    public Result<List<MinutesListItemVO>> list() {
        return Result.ok(minutesPipelineService.listUserMinutes(StpUtil.getLoginIdAsLong()));
    }

    @Operation(summary = "按会议 ID 获取纪要完整详情（含时间戳分段与结构化摘要）")
    @GetMapping("/{meetingId}")
    public Result<MinutesDetailVO> detail(@PathVariable Long meetingId) {
        return Result.ok(minutesPipelineService.getMinutesDetail(StpUtil.getLoginIdAsLong(), meetingId));
    }

    @Operation(summary = "手动触发 / 重新转录指定会议的 Whisper 语音转写任务")
    @PostMapping("/{meetingId}/retranscribe")
    public Result<TranscribeProgressVO> retranscribe(@PathVariable Long meetingId) {
        long uid = StpUtil.getLoginIdAsLong();
        return Result.ok("已启动异步转录任务", minutesPipelineService.triggerManualTranscribe(uid, meetingId));
    }

    @Operation(summary = "SSE 实时订阅会议转录进度（支持 ?token= 查询参数鉴权）")
    @GetMapping(value = "/{meetingId}/progress", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribeProgress(@PathVariable Long meetingId) {
        return minutesPipelineService.subscribeProgress(StpUtil.getLoginIdAsLong(), meetingId);
    }

    @Operation(summary = "导出会议纪要文件（支持 md / txt 格式）")
    @GetMapping("/{meetingId}/export")
    public ResponseEntity<byte[]> exportMinutes(
            @PathVariable Long meetingId,
            @RequestParam(value = "format", defaultValue = "md") String format
    ) {
        long uid = StpUtil.getLoginIdAsLong();
        boolean isTxt = "txt".equalsIgnoreCase(format);
        String ext = isTxt ? "txt" : "md";
        String text = minutesPipelineService.renderExportContent(uid, meetingId, ext);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("meeting_minutes_" + meetingId + "." + ext, StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(new MediaType("text", isTxt ? "plain" : "markdown", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(bytes);
    }
}
