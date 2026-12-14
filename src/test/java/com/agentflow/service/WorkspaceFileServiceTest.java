package com.agentflow.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceFileServiceTest {

    private final WorkspaceFileService service = new WorkspaceFileService();

    @Test
    void shouldRejectTraversalAbsoluteAndGitPaths() {
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath("../evil.txt"));
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath("docs/../../evil.txt"));
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath("/etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath("C:\\Windows\\win.ini"));
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath(".git/config"));
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath("docs/.git/hooks/x"));
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath("   "));
        assertThrows(IllegalArgumentException.class, () -> service.sanitizeRelativePath(null));
    }

    @Test
    void shouldNormalizeValidPaths() {
        assertEquals("docs/a.md", service.sanitizeRelativePath("./docs/a.md"));
        assertEquals("src/main/App.java", service.sanitizeRelativePath("src\\main\\App.java"));
        assertEquals("docs/b.md", service.sanitizeRelativePath("docs//b.md"));
    }

    @Test
    void shouldWriteListAndReadFiles(@TempDir Path tmp) throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("docs/a.md", "# A\n");
        files.put("src/App.java", "class App {}\n");

        var written = service.writeAll(tmp, files);

        assertEquals(2, written.size());
        assertTrue(Files.exists(tmp.resolve("docs/a.md")));
        assertEquals("# A\n", service.readFile(tmp, "docs/a.md"));
        assertTrue(service.listFiles(tmp).contains("src/App.java"));
        assertTrue(service.listFiles(tmp).contains("docs/a.md"));
    }

    @Test
    void shouldRejectEscapeOnResolve(@TempDir Path tmp) {
        assertThrows(IllegalArgumentException.class, () -> service.resolve(tmp, "../x.txt"));
        assertThrows(IllegalArgumentException.class, () -> service.resolve(tmp, ".git/HEAD"));
    }
}
