package com.agentflow.service;

import com.agentflow.common.NotFoundException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 工作区文件读写：所有 Agent 产出必须经过这里落盘，负责路径穿越防护与大小限制。
 */
@Component
public class WorkspaceFileService {

    public record WrittenFile(String path, String content, int size) {
    }

    private static final int MAX_FILES = 200;
    private static final int MAX_FILE_BYTES = 512 * 1024;
    private static final int MAX_TOTAL_BYTES = 3 * 1024 * 1024;
    private static final Set<String> IGNORED_DIRS = Set.of(".git", "target", "build", "out", "node_modules", ".idea", ".vscode");

    /**
     * 校验并规范化相对路径；拒绝绝对路径、路径穿越、.git 目录。
     */
    public String sanitizeRelativePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new IllegalArgumentException("文件路径不能为空");
        }
        String p = rawPath.trim().replace('\\', '/');
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        if (p.startsWith("/") || p.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("禁止使用绝对路径: " + rawPath);
        }
        if (p.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("非法路径: " + rawPath);
        }
        for (String seg : p.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) {
                continue;
            }
            if ("..".equals(seg)) {
                throw new IllegalArgumentException("禁止路径穿越: " + rawPath);
            }
            if (".git".equalsIgnoreCase(seg)) {
                throw new IllegalArgumentException("禁止写入 .git 目录: " + rawPath);
            }
        }
        String normalized = Paths.get(p).normalize().toString().replace('\\', '/');
        if (normalized.isEmpty() || ".".equals(normalized)) {
            throw new IllegalArgumentException("非法路径: " + rawPath);
        }
        return normalized;
    }

    public Path resolve(Path workspace, String relativePath) {
        String safe = sanitizeRelativePath(relativePath);
        Path base = workspace.toAbsolutePath().normalize();
        Path target = base.resolve(safe).normalize();
        if (!target.startsWith(base)) {
            throw new IllegalArgumentException("路径越界: " + relativePath);
        }
        return target;
    }

    /**
     * 批量写入阶段产出文件（内容均为 UTF-8 文本），带文件数量/大小上限保护。
     */
    public List<WrittenFile> writeAll(Path workspace, Map<String, String> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        if (files.size() > MAX_FILES) {
            throw new IllegalArgumentException("单阶段产出文件数超过上限 " + MAX_FILES + "（实际 " + files.size() + "）");
        }
        List<WrittenFile> written = new ArrayList<>();
        int totalBytes = 0;
        for (Map.Entry<String, String> entry : files.entrySet()) {
            String relative = sanitizeRelativePath(entry.getKey());
            String content = entry.getValue() == null ? "" : entry.getValue();
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_FILE_BYTES) {
                throw new IllegalArgumentException("文件过大（上限 " + (MAX_FILE_BYTES / 1024) + "KB）: " + relative);
            }
            totalBytes += bytes.length;
            if (totalBytes > MAX_TOTAL_BYTES) {
                throw new IllegalArgumentException("单阶段产出总大小超过上限 " + (MAX_TOTAL_BYTES / 1024 / 1024) + "MB");
            }
            Path target = resolve(workspace, relative);
            try {
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.writeString(target, content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("写入文件失败 " + relative + ": " + e.getMessage(), e);
            }
            written.add(new WrittenFile(relative, content, bytes.length));
        }
        return written;
    }

    /** 列出工作区内的文件（排除 .git / target 等目录），按路径排序 */
    public List<String> listFiles(Path workspace) {
        if (workspace == null || !Files.isDirectory(workspace)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(workspace, 16)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> !isIgnored(workspace, p))
                    .map(p -> workspace.relativize(p).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("列出工作区文件失败: " + e.getMessage(), e);
        }
    }

    public String readFile(Path workspace, String relativePath) {
        Path target = resolve(workspace, relativePath);
        try {
            if (!Files.isRegularFile(target)) {
                throw new NotFoundException("文件不存在: " + relativePath);
            }
            return Files.readString(target, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取文件失败 " + relativePath + ": " + e.getMessage(), e);
        }
    }

    private boolean isIgnored(Path workspace, Path file) {
        Path rel = workspace.relativize(file);
        for (Path part : rel) {
            if (IGNORED_DIRS.contains(part.toString())) {
                return true;
            }
        }
        return false;
    }
}
