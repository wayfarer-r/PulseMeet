package com.pulsemeet.common;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 外部命令行进程安全执行器（单一职责封装）
 * <p>
 * 负责调用 FFmpeg、本地 Whisper 等外部二进制程序：
 * 1. 使用独立守护线程并发排空 stdout/stderr，避免操作系统管道缓冲区写满引发进程死锁；
 * 2. 支持超时强制回收（destroyForcibly）与可选行回调（便于实时解析转码/转录进度）。
 * </p>
 */
@Slf4j
@Component
public class ProcessExecutor {

    @FunctionalInterface
    public interface LineConsumer {
        void onLine(String line);
    }

    @Getter
    @AllArgsConstructor
    public static class ExecutionResult {
        private final int exitCode;
        private final String stdout;
        private final String stderr;
        private final boolean timedOut;

        public boolean isSuccess() {
            return !timedOut && exitCode == 0;
        }
    }

    public ExecutionResult execute(List<String> command, long timeoutSeconds) {
        return execute(command, null, timeoutSeconds, null);
    }

    public ExecutionResult execute(List<String> command, File workingDir, long timeoutSeconds, LineConsumer stderrConsumer) {
        log.info("执行外部命令: {}", String.join(" ", command));
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workingDir != null && workingDir.exists()) {
            pb.directory(workingDir);
        }

        Process process = null;
        try {
            process = pb.start();
            StringBuilder stdoutBuf = new StringBuilder();
            StringBuilder stderrBuf = new StringBuilder();

            Thread stdoutThread = startStreamReader(process.getInputStream(), stdoutBuf, null, "proc-stdout");
            Thread stderrThread = startStreamReader(process.getErrorStream(), stderrBuf, stderrConsumer, "proc-stderr");

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                log.error("外部命令执行超时（{}s），强制终止: {}", timeoutSeconds, command.get(0));
                process.destroyForcibly();
                joinQuietly(stdoutThread);
                joinQuietly(stderrThread);
                return new ExecutionResult(-1, stdoutBuf.toString(), stderrBuf.toString(), true);
            }

            joinQuietly(stdoutThread);
            joinQuietly(stderrThread);
            int exitCode = process.exitValue();
            return new ExecutionResult(exitCode, stdoutBuf.toString(), stderrBuf.toString(), false);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "外部进程执行被中断: " + ex.getMessage());
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "启动外部程序失败 [" + command.get(0) + "]: " + ex.getMessage());
        }
    }

    private Thread startStreamReader(InputStream inputStream, StringBuilder buffer, LineConsumer consumer, String threadName) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (buffer.length() < 200_000) {
                        buffer.append(line).append('\n');
                    }
                    if (consumer != null) {
                        try {
                            consumer.onLine(line);
                        } catch (Exception callbackEx) {
                            log.debug("进程输出行回调异常: {}", callbackEx.getMessage());
                        }
                    }
                }
            } catch (IOException ex) {
                log.debug("读取子进程流结束: {}", ex.getMessage());
            }
        }, threadName);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void joinQuietly(Thread thread) {
        try {
            thread.join(3000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
