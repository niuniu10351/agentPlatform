package com.agentflow.agent;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 Agent 输出中的「文件块协议」：
 *
 * <pre>
 * === FILE: docs/01-requirements.md ===
 * ...文件内容...
 * === END FILE ===
 *
 * === SUMMARY ===
 * 阶段总结（可选）
 * </pre>
 *
 * 同时兼容 {@code <<<FILE: path>>> ... <<<END FILE>>>} 写法。
 * 解析器只负责提取，路径合法性由写入层（WorkspaceFileService）校验。
 */
public final class FileBlockParser {

    public record ParseResult(Map<String, String> files, String summary) {
    }

    private static final Pattern FILE_START = Pattern.compile(
            "^(?:={3,}\\s*FILE:\\s*(.+?)\\s*={3,}|<<<\\s*FILE:\\s*(.+?)\\s*>>>)$");
    private static final Pattern END_FILE = Pattern.compile(
            "^(?:={3,}\\s*END\\s*FILE\\s*={3,}|<<<\\s*END\\s*FILE\\s*>>>)$");
    private static final Pattern SUMMARY_START = Pattern.compile("^={3,}\\s*SUMMARY\\s*={3,}$");

    private FileBlockParser() {
    }

    public static ParseResult parse(String raw) {
        Map<String, String> files = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return new ParseResult(files, "");
        }
        String text = raw.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = text.split("\n", -1);

        String currentPath = null;
        StringBuilder buffer = null;
        boolean inSummary = false;
        StringBuilder summaryBuffer = null;

        for (String line : lines) {
            String trimmed = line.trim();

            Matcher matcher = FILE_START.matcher(trimmed);
            if (matcher.matches()) {
                if (currentPath != null) {
                    putFile(files, currentPath, buffer);
                }
                String path = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                currentPath = cleanPath(path);
                buffer = new StringBuilder();
                inSummary = false;
                continue;
            }
            if (END_FILE.matcher(trimmed).matches()) {
                if (currentPath != null) {
                    putFile(files, currentPath, buffer);
                }
                currentPath = null;
                buffer = null;
                continue;
            }
            if (SUMMARY_START.matcher(trimmed).matches()) {
                if (currentPath != null) {
                    putFile(files, currentPath, buffer);
                }
                currentPath = null;
                buffer = null;
                inSummary = true;
                summaryBuffer = new StringBuilder();
                continue;
            }
            if (inSummary) {
                summaryBuffer.append(line).append('\n');
            } else if (currentPath != null) {
                buffer.append(line).append('\n');
            }
            // 文件块之外的闲聊内容被忽略
        }
        if (currentPath != null) {
            putFile(files, currentPath, buffer);
        }
        String summary = summaryBuffer == null ? "" : summaryBuffer.toString().trim();
        return new ParseResult(files, summary);
    }

    private static String cleanPath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String p = rawPath.trim();
        // 去掉模型可能加的引号 / 反引号
        while (p.length() >= 2 && ((p.startsWith("`") && p.endsWith("`")) || (p.startsWith("\"") && p.endsWith("\"")))) {
            p = p.substring(1, p.length() - 1).trim();
        }
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        return p;
    }

    private static void putFile(Map<String, String> files, String path, StringBuilder buffer) {
        if (path == null || path.isBlank()) {
            return;
        }
        String content = normalizeContent(buffer == null ? "" : buffer.toString());
        files.put(path, content);
    }

    private static String normalizeContent(String content) {
        String c = content.replaceAll("^\\n+", "").replaceAll("\\n+$", "");
        if (c.isEmpty()) {
            return "";
        }
        // 模型有时会把整个文件内容再包一层 ``` 代码围栏，这里剥掉
        String[] lines = c.split("\n", -1);
        if (lines.length >= 2 && lines[0].matches("^```[\\w+-]*$") && lines[lines.length - 1].trim().equals("```")) {
            c = String.join("\n", Arrays.copyOfRange(lines, 1, lines.length - 1));
            c = c.replaceAll("^\\n+", "").replaceAll("\\n+$", "");
        }
        return c + "\n";
    }
}
