package com.pulsemeet.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 本地文件存储目录初始化与路径规范管理
 * 自动创建 videos / audios / minutes / temp / models 子目录
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StorageConfig {

    private final MeetingProperties meetingProperties;

    private Path rootPath;
    private Path videosDir;
    private Path audiosDir;
    private Path minutesDir;
    private Path tempDir;
    private Path modelsDir;

    @PostConstruct
    public void initDirectories() {
        this.rootPath = Paths.get(meetingProperties.getStorage().getRootDir()).toAbsolutePath().normalize();
        this.videosDir = rootPath.resolve("videos");
        this.audiosDir = rootPath.resolve("audios");
        this.minutesDir = rootPath.resolve("minutes");
        this.tempDir = rootPath.resolve("temp");
        this.modelsDir = rootPath.resolve("models");

        createDirIfNotExists(rootPath);
        createDirIfNotExists(videosDir);
        createDirIfNotExists(audiosDir);
        createDirIfNotExists(minutesDir);
        createDirIfNotExists(tempDir);
        createDirIfNotExists(modelsDir);

        log.info("PulseMeet 本地存储目录初始化完成: {}", rootPath);
    }

    private void createDirIfNotExists(Path dir) {
        try {
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("无法创建本地存储目录: " + dir, ex);
        }
    }

    public Path getRootPath() {
        return rootPath;
    }

    public Path getVideosDir() {
        return videosDir;
    }

    public Path getAudiosDir() {
        return audiosDir;
    }

    public Path getMinutesDir() {
        return minutesDir;
    }

    public Path getTempDir() {
        return tempDir;
    }

    public Path getModelsDir() {
        return modelsDir;
    }

    /**
     * 安全解析相对路径并校验不越出 rootPath（防目录穿越）
     */
    public Path resolveSafePath(String storedPath) {
        Path path = Paths.get(storedPath);
        Path resolved = path.isAbsolute() ? path.normalize() : rootPath.resolve(path).normalize();
        if (!resolved.startsWith(rootPath)) {
            throw new SecurityException("非法文件路径访问: " + storedPath);
        }
        return resolved;
    }

    /**
     * 转为相对存储路径（统一使用正斜杠存库，跨平台友好）
     */
    public String toRelativePath(Path absolutePath) {
        return rootPath.relativize(absolutePath.toAbsolutePath().normalize())
                .toString()
                .replace('\\', '/');
    }
}
