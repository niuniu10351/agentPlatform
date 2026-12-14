package com.agentflow.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileBlockParserTest {

    @Test
    void shouldParseMultipleFileBlocksAndSummary() {
        String raw = """
                preamble text ignored
                === FILE: docs/01-requirements.md ===
                # 需求

                - 条目一
                === END FILE ===
                === FILE: src/main/java/Demo.java ===
                ```java
                class Demo {}
                ```
                === END FILE ===
                === SUMMARY ===
                产出了两个文件
                """;
        FileBlockParser.ParseResult result = FileBlockParser.parse(raw);

        assertEquals(2, result.files().size());
        assertEquals("# 需求\n\n- 条目一\n", result.files().get("docs/01-requirements.md"));
        assertEquals("class Demo {}\n", result.files().get("src/main/java/Demo.java"));
        assertEquals("产出了两个文件", result.summary());
    }

    @Test
    void shouldSupportAngleBracketSyntax() {
        String raw = "<<<FILE: a.txt>>>\nhello\n<<<END FILE>>>\n";
        FileBlockParser.ParseResult result = FileBlockParser.parse(raw);

        assertEquals("hello\n", result.files().get("a.txt"));
    }

    @Test
    void shouldStripLeadingDotSlashAndBackticks() {
        String raw = "=== FILE: `./docs/x.md` ===\ncontent\n=== END FILE ===\n";
        FileBlockParser.ParseResult result = FileBlockParser.parse(raw);

        assertTrue(result.files().containsKey("docs/x.md"));
        assertEquals("content\n", result.files().get("docs/x.md"));
    }

    @Test
    void shouldReturnEmptyWhenNoBlocks() {
        FileBlockParser.ParseResult result = FileBlockParser.parse("just plain text");

        assertTrue(result.files().isEmpty());
        assertEquals("", result.summary());
    }

    @Test
    void shouldClosePreviousBlockWhenNextFileStartsWithoutEndMarker() {
        String raw = "=== FILE: a.txt ===\nA\n=== FILE: b.txt ===\nB\n=== END FILE ===\n";
        FileBlockParser.ParseResult result = FileBlockParser.parse(raw);

        assertEquals("A\n", result.files().get("a.txt"));
        assertEquals("B\n", result.files().get("b.txt"));
    }

    @Test
    void shouldHandleEmptyAndNullInput() {
        assertTrue(FileBlockParser.parse(null).files().isEmpty());
        assertTrue(FileBlockParser.parse("   ").files().isEmpty());
        assertFalse(FileBlockParser.parse("=== FILE: x ===\n=== END FILE ===").files().get("x").contains("x"));
    }

    @Test
    void shouldParseWindowsLineEndings() {
        String raw = "=== FILE: a.md ===\r\nline1\r\nline2\r\n=== END FILE ===\r\n";
        FileBlockParser.ParseResult result = FileBlockParser.parse(raw);

        assertEquals("line1\nline2\n", result.files().get("a.md"));
    }
}
