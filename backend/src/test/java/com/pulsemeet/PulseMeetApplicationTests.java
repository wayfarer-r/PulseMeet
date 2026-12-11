package com.pulsemeet;

import com.pulsemeet.config.StorageConfig;
import com.pulsemeet.mapper.MeetingMinutesMapper;
import com.pulsemeet.mapper.MeetingRecordMapper;
import com.pulsemeet.mapper.MemberRechargeLogMapper;
import com.pulsemeet.mapper.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class PulseMeetApplicationTests {

    @Autowired
    private SysUserMapper sysUserMapper;
    @Autowired
    private MemberRechargeLogMapper rechargeLogMapper;
    @Autowired
    private MeetingRecordMapper meetingRecordMapper;
    @Autowired
    private MeetingMinutesMapper meetingMinutesMapper;
    @Autowired
    private StorageConfig storageConfig;

    @Test
    void contextLoadsAndInfrastructureReady() {
        assertThat(sysUserMapper.selectCount(null)).isGreaterThanOrEqualTo(0L);
        assertThat(rechargeLogMapper.selectCount(null)).isGreaterThanOrEqualTo(0L);
        assertThat(meetingRecordMapper.selectCount(null)).isGreaterThanOrEqualTo(0L);
        assertThat(meetingMinutesMapper.selectCount(null)).isGreaterThanOrEqualTo(0L);
        assertThat(Files.isDirectory(storageConfig.getVideosDir())).isTrue();
        assertThat(Files.isDirectory(storageConfig.getAudiosDir())).isTrue();
        assertThat(Files.isDirectory(storageConfig.getMinutesDir())).isTrue();
    }
}
