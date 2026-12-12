package com.pulsemeet.dto;

import com.pulsemeet.engine.whisper.TranscriptSegment;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
@Schema(description = "编辑保存会议纪要请求")
public class UpdateMinutesRequest {

    @Schema(description = "会议纪要标题")
    @NotBlank(message = "纪要标题不能为空")
    @Size(min = 2, max = 120, message = "纪要标题长度须在 2-120 字之间")
    private String title;

    @Schema(description = "AI 结构化摘要 Markdown")
    private String summaryMd;

    @Schema(description = "完整逐字稿文本")
    private String content;

    @Schema(description = "可选：更新后的带时间戳分段列表")
    private List<TranscriptSegment> segments;
}
