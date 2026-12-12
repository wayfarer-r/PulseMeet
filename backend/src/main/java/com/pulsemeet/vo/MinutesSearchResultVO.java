package com.pulsemeet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
@Schema(description = "会议纪要关键字检索汇总结果")
public class MinutesSearchResultVO {

    private String keyword;
    private int totalMeetings;
    private int totalMatches;
    private List<MinutesListItemVO> items;
}
