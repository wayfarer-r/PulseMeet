package com.pulsemeet.service;

import com.pulsemeet.config.StorageConfig;
import com.pulsemeet.dto.RegisterRequest;
import com.pulsemeet.dto.StartMeetingRequest;
import com.pulsemeet.dto.UpdateMinutesRequest;
import com.pulsemeet.engine.whisper.TranscriptSegment;
import com.pulsemeet.mapper.SysUserMapper;
import com.pulsemeet.vo.MeetingVO;
import com.pulsemeet.vo.MinutesDetailVO;
import com.pulsemeet.vo.MinutesSearchResultVO;
import com.pulsemeet.vo.UserProfileVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@DisplayName("会议纪要 ngram 全文检索、单字兜底与在线编辑双重持久化测试")
class MinutesSearchServiceTest {

    @Autowired
    private AuthService authService;
    @Autowired
    private MeetingService meetingService;
    @Autowired
    private MinutesSearchService minutesSearchService;
    @Autowired
    private SysUserMapper sysUserMapper;
    @Autowired
    private StorageConfig storageConfig;

    @Test
    @DisplayName("完整验证：编辑双重落盘 -> ngram 中文词检索 -> 单字 LIKE 兜底 -> 日期范围过滤")
    void searchAndDualPersistMinutesEndToEnd() throws Exception {
        String uname = "ut_srch_" + UUID.randomUUID().toString().substring(0, 8);
        Long userId = null;
        Path createdLocalFile = null;

        try {
            RegisterRequest reg = new RegisterRequest();
            reg.setUsername(uname);
            reg.setPassword("Pass123456");
            reg.setMemberName("检索测试员");
            reg.setContact("13900139000");
            UserProfileVO user = authService.register(reg);
            userId = user.getId();

            StartMeetingRequest startReq = new StartMeetingRequest();
            startReq.setTitle("Q4 预算审批与架构评审会议");
            startReq.setPlannedDurationSec(120);
            MeetingVO meeting = meetingService.startMeeting(userId, startReq);

            // 在线编辑保存（触发 MySQL 更新 + 本地 .md 文件落盘）
            UpdateMinutesRequest editReq = new UpdateMinutesRequest();
            editReq.setTitle("Q4 预算审批与架构评审会议");
            editReq.setSummaryMd("## 会议摘要\n明确缩短预算审批流程周期并落地 FFmpeg 归档方案。");
            editReq.setContent("张伟发言：本次重点在于优化预算审批流程。王磊发言：明天提交预算审批明细表。");
            editReq.setSegments(List.of(
                    TranscriptSegment.builder().id(0).startSec(12.5).endSec(20.0).text("张伟发言：本次重点在于优化预算审批流程。").build(),
                    TranscriptSegment.builder().id(1).startSec(20.0).endSec(28.0).text("王磊发言：明天提交预算审批明细表。").build()
            ));

            MinutesDetailVO saved = minutesSearchService.updateMinutes(userId, meeting.getId(), editReq);
            assertThat(saved.getFilePath()).isNotBlank();
            createdLocalFile = storageConfig.resolveSafePath(saved.getFilePath());
            assertThat(Files.exists(createdLocalFile)).isTrue();
            String diskContent = Files.readString(createdLocalFile, StandardCharsets.UTF_8);
            assertThat(diskContent).contains("预算审批").contains("[00:12]");

            // 1. 多字词检索（命中 ngram + 统计多处命中 + 上下文摘录）
            MinutesSearchResultVO multiHit = minutesSearchService.search(
                    userId, "预算审批", LocalDate.now().minusDays(1), LocalDate.now().plusDays(1), 2
            );
            assertThat(multiHit.getTotalMeetings()).isEqualTo(1);
            assertThat(multiHit.getTotalMatches()).isGreaterThanOrEqualTo(3);
            assertThat(multiHit.getItems().get(0).getSnippet()).contains("预算审批");

            // 2. 单字查询兜底验证（ngram_token_size=2 下靠 LIKE 兜底保证命中）
            MinutesSearchResultVO singleCharHit = minutesSearchService.search(userId, "算", null, null, null);
            assertThat(singleCharHit.getTotalMeetings()).isEqualTo(1);

            // 3. 日期范围排除验证
            MinutesSearchResultVO outOfRange = minutesSearchService.search(
                    userId, "预算审批", LocalDate.now().minusDays(30), LocalDate.now().minusDays(5), null
            );
            assertThat(outOfRange.getTotalMeetings()).isZero();
        } finally {
            if (createdLocalFile != null) {
                Files.deleteIfExists(createdLocalFile);
            }
            if (userId != null) {
                // ON DELETE CASCADE 自动级联清理测试用户下的 meeting_record 与 meeting_minutes
                sysUserMapper.deleteById(userId);
            }
        }
    }
}
