package com.pulsemeet.engine;

import com.pulsemeet.common.ProcessExecutor;
import com.pulsemeet.config.MeetingProperties;
import com.pulsemeet.config.StorageConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@DisplayName("FFmpeg 真实转码 MP4 与 16kHz 单声道 WAV 抽离测试")
class FFmpegServiceTest {

    @Autowired
    private FFmpegService ffmpegService;
    @Autowired
    private ProcessExecutor processExecutor;
    @Autowired
    private MeetingProperties meetingProperties;
    @Autowired
    private StorageConfig storageConfig;

    @Test
    @DisplayName("输入 WebM 合成流 -> 输出标准 MP4 与 16kHz 单声道 WAV 并校验 WAV 头")
    void transcodesWebmToMp4AndMono16kWav() throws Exception {
        Path sampleWebm = storageConfig.getTempDir().resolve("ut_sample_recording.webm");
        FFmpegService.ProcessedMedia processed = null;

        try {
            // 使用本机 FFmpeg 生成 2 秒带画面与音频的测试 WebM 流
            List<String> synthCmd = List.of(
                    meetingProperties.getFfmpeg().getPath(),
                    "-y",
                    "-f", "lavfi", "-i", "testsrc=duration=2:size=320x240:rate=15",
                    "-f", "lavfi", "-i", "sine=frequency=440:duration=2",
                    "-c:v", "libvpx",
                    "-c:a", "libopus",
                    sampleWebm.toAbsolutePath().toString()
            );
            ProcessExecutor.ExecutionResult synthResult = processExecutor.execute(synthCmd, 30);
            assertThat(synthResult.isSuccess()).as("合成测试 WebM 失败: %s", synthResult.getStderr()).isTrue();
            assertThat(Files.exists(sampleWebm)).isTrue();

            // 执行 FFmpegService 转码封装 + 音频抽离
            processed = ffmpegService.processUploadedRecording(sampleWebm, 99999L);

            assertThat(Files.exists(processed.getVideoAbsolutePath())).isTrue();
            assertThat(Files.size(processed.getVideoAbsolutePath())).isGreaterThan(1000L);
            assertThat(processed.getVideoRelativePath()).startsWith("videos/").endsWith(".mp4");

            assertThat(Files.exists(processed.getAudioAbsolutePath())).isTrue();
            assertThat(Files.size(processed.getAudioAbsolutePath())).isGreaterThan(32_000L);
            assertThat(processed.getAudioRelativePath()).startsWith("audios/").endsWith(".wav");

            // 解析 WAV 文件 44 字节 RIFF 头，严格验证 16kHz 单声道 16-bit PCM
            byte[] header = Files.readAllBytes(processed.getAudioAbsolutePath());
            String riff = new String(header, 0, 4);
            String wave = new String(header, 8, 4);
            short channels = ByteBuffer.wrap(header, 22, 2).order(ByteOrder.LITTLE_ENDIAN).getShort();
            int sampleRate = ByteBuffer.wrap(header, 24, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            short bitsPerSample = ByteBuffer.wrap(header, 34, 2).order(ByteOrder.LITTLE_ENDIAN).getShort();

            assertThat(riff).isEqualTo("RIFF");
            assertThat(wave).isEqualTo("WAVE");
            assertThat(channels).isEqualTo((short) 1);
            assertThat(sampleRate).isEqualTo(16000);
            assertThat(bitsPerSample).isEqualTo((short) 16);
        } finally {
            Files.deleteIfExists(sampleWebm);
            if (processed != null) {
                Files.deleteIfExists(processed.getVideoAbsolutePath());
                Files.deleteIfExists(processed.getAudioAbsolutePath());
            }
        }
    }
}
