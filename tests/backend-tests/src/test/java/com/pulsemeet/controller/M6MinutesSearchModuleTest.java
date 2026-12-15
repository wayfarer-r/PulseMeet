package com.pulsemeet.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.dto.StartMeetingRequest;
import com.pulsemeet.dto.UpdateMinutesRequest;
import com.pulsemeet.entity.MeetingMinutes;
import com.pulsemeet.service.MeetingService;
import com.pulsemeet.service.MinutesSearchService;
import com.pulsemeet.support.BaseIntegrationTestSupport;
import com.pulsemeet.vo.LoginVO;
import com.pulsemeet.vo.MeetingVO;
import com.pulsemeet.vo.MinutesDetailVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("M6 会议纪要查询模块（ngram 全文检索、单字兜底、组合筛选与防注入/防越权）专项测试")
class M6MinutesSearchModuleTest extends BaseIntegrationTestSupport {

    @Autowired
    private MeetingService meetingService;
    @Autowired
    private MinutesSearchService minutesSearchService;

    @Test
    @DisplayName("M6-TC-01 ~ M6-TC-05: 多字 ngram 检索、单字 LIKE 兜底、三字段大小写匹配、长文片段摘录与空词/无命中处理")
    void m6Tc01To05_fullTextSearchSingleCharCaseInsensitiveSnippetAndEmptyHandling() throws Exception {
        LoginVO login = registerAndLoginTestUser("m6_search");
        Long uid = login.getUser().getId();

        // 纪要 1：含多处“预算审批”，且英文标题含 Sprint，长文第 200+ 字处含“架构演进”
        String filler = "常规项目进度同步内容填充文本，确保总字符长度超过两百字以验证上下文摘录能力。".repeat(6);
        saveSampleMinutes(uid, "Sprint12 预算审批专题会",
                "## 会议摘要\n核心风险可控，明确预算审批提速方案。",
                filler + "关键结论：下季度重点推进微服务架构演进与 FFmpeg 容器化部署，完成预算审批闭环。");

        // 纪要 2：不含预算审批的无关联会议
        saveSampleMinutes(uid, "行政后勤例会", "## 摘要\n采购办公桌椅。", "确认下周一统一配送绿植与饮水机。");

        // M6-TC-01: 中文多字词 ngram 全文检索 + 命中统计（标题1处 + 摘要1处 + 正文1处 = 3处）
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "预算审批"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.totalMeetings").value(1))
                .andExpect(jsonPath("$.data.totalMatches").value(3));

        // M6-TC-02: 单个汉字“算” LIKE 兜底防漏召回
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "算"))
                .andExpect(jsonPath("$.data.totalMeetings").value(1));

        // M6-TC-03: 标题（sprint 小写）、摘要（风险可控）、正文（ffmpeg 小写）三字段独立命中
        for (String kw : new String[]{"sprint", "风险可控", "ffmpeg"}) {
            mockMvc.perform(get("/api/minutes/search")
                            .header("token", login.getToken())
                            .param("keyword", kw))
                    .andExpect(jsonPath("$.data.totalMeetings").value(1))
                    .andExpect(jsonPath("$.data.totalMatches").value(1));
        }

        // M6-TC-04: 长文本后半段命中“架构演进”自动截取带省略号上下文片段
        String snipResp = mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "架构演进"))
                .andExpect(jsonPath("$.data.totalMeetings").value(1))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String snippet = parseResultJson(snipResp).path("data").path("items").get(0).path("snippet").asText();
        assertThat(snippet).contains("架构演进").startsWith("…");

        // M6-TC-05: 首尾空格自动 trim、空关键字返回全量 2 场、不存在关键字返回 0 场
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "  预算审批  "))
                .andExpect(jsonPath("$.data.totalMeetings").value(1));

        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "   "))
                .andExpect(jsonPath("$.data.totalMeetings").value(2))
                .andExpect(jsonPath("$.data.totalMatches").value(0));

        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "火星基地999"))
                .andExpect(jsonPath("$.data.totalMeetings").value(0))
                .andExpect(jsonPath("$.data.items.length()").value(0));
    }

    @Test
    @DisplayName("M6-TC-06: 单日边界（startDate == endDate）+ 状态胶囊 + 关键字多条件组合过滤")
    void m6Tc06_dateRangeAndStatusCombinedFiltering() throws Exception {
        LoginVO login = registerAndLoginTestUser("m6_filter");
        Long uid = login.getUser().getId();

        // 1 条已完成纪要（status=2）
        saveSampleMinutes(uid, "已完成评审会", "摘要", "包含组合过滤关键字");

        // 1 条待转录纪要（status=0）
        StartMeetingRequest startReq = new StartMeetingRequest();
        startReq.setTitle("待转录评审会");
        startReq.setPlannedDurationSec(60);
        MeetingVO pendingMeeting = meetingService.startMeeting(uid, startReq);
        MeetingMinutes pendingMin = new MeetingMinutes();
        pendingMin.setMeetingId(pendingMeeting.getId());
        pendingMin.setUserId(uid);
        pendingMin.setTitle("待转录评审会");
        pendingMin.setContent("包含组合过滤关键字但尚未完成");
        pendingMin.setTranscribeStatus(0);
        meetingMinutesMapper.insert(pendingMin);

        String today = LocalDate.now().toString();
        String pastStart = LocalDate.now().minusDays(30).toString();
        String pastEnd = LocalDate.now().minusDays(20).toString();

        // 今日同一天 + status=2 + 关键字 -> 仅召回已完成的那 1 条
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "组合过滤")
                        .param("startDate", today)
                        .param("endDate", today)
                        .param("status", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalMeetings").value(1))
                .andExpect(jsonPath("$.data.items[0].title").value("已完成评审会"));

        // 空白历史日期区间 -> 0 条
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", login.getToken())
                        .param("keyword", "组合过滤")
                        .param("startDate", pastStart)
                        .param("endDate", pastEnd))
                .andExpect(jsonPath("$.data.totalMeetings").value(0));
    }

    @Test
    @DisplayName("M6-TC-07 & M6-TC-08: SQL 注入防护、XSS/正则特殊文本安全存取与多用户纪要检索/导出越权隔离")
    void m6Tc07And08_sqlInjectionPreventionSpecialTextAndMultiTenantIsolation() throws Exception {
        LoginVO userA = registerAndLoginTestUser("m6_userA");
        LoginVO userB = registerAndLoginTestUser("m6_userB");

        MinutesDetailVO minA = saveSampleMinutes(
                userA.getUser().getId(),
                "用户A绝密战略会议",
                "摘要",
                "内容含脚本 <script>alert('xss')</script> 与正则符号 [测试](a+b)* 及绝密战略代号"
        );
        saveSampleMinutes(userB.getUser().getId(), "用户B日常周会", "摘要", "普通开发排期记录");

        // M6-TC-07: 用户 B 输入 SQL 注入载荷，绝不能注入越权查出用户 A 或绕过条件全表召回
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", userB.getToken())
                        .param("keyword", "' OR '1'='1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.totalMeetings").value(0));

        // 用户 A 搜索 <script> 文本能正常作为普通字符串检索返回
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", userA.getToken())
                        .param("keyword", "<script>"))
                .andExpect(jsonPath("$.data.totalMeetings").value(1));

        // M6-TC-08: 用户 B 搜索用户 A 专属关键词“绝密战略”返回 0 条
        mockMvc.perform(get("/api/minutes/search")
                        .header("token", userB.getToken())
                        .param("keyword", "绝密战略"))
                .andExpect(jsonPath("$.data.totalMeetings").value(0));

        // 用户 B 直调用户 A 的纪要详情、编辑、导出接口全部返回 code=403
        Long meetingIdA = minA.getMeetingId();
        mockMvc.perform(get("/api/minutes/{meetingId}", meetingIdA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));

        mockMvc.perform(put("/api/minutes/{meetingId}", meetingIdA)
                        .header("token", userB.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "恶意篡改标题",
                                "summaryMd", "篡改",
                                "content", "篡改"
                        ))))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));

        mockMvc.perform(get("/api/minutes/{meetingId}/export", meetingIdA).header("token", userB.getToken()))
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
    }

    private MinutesDetailVO saveSampleMinutes(Long userId, String title, String summary, String content) {
        StartMeetingRequest start = new StartMeetingRequest();
        start.setTitle(title);
        start.setPlannedDurationSec(120);
        MeetingVO meeting = meetingService.startMeeting(userId, start);

        UpdateMinutesRequest update = new UpdateMinutesRequest();
        update.setTitle(title);
        update.setSummaryMd(summary);
        update.setContent(content);
        MinutesDetailVO detail = minutesSearchService.updateMinutes(userId, meeting.getId(), update);
        if (detail.getFilePath() != null && !detail.getFilePath().isBlank()) {
            trackFileForCleanup(storageConfig.resolveSafePath(detail.getFilePath()));
        }
        return detail;
    }
}
