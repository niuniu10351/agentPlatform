package com.agentflow.cicd;

import com.agentflow.config.AgentFlowProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CiServiceTest {

    @Test
    void shouldResolveMavenCommandForPomProject(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("pom.xml"), "<project/>");
        AgentFlowProperties props = new AgentFlowProperties();
        props.getCi().setMvnCommand("mvn");

        CiService ci = new CiService(props, null, null);
        List<String> cmd = ci.resolveBuildCommand(tmp);

        assertEquals("mvn", cmd.get(0));
        assertTrue(cmd.contains("test"));
        assertTrue(cmd.contains("-B"));
    }

    @Test
    void shouldPreferMavenWrapperWhenPresent(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("pom.xml"), "<project/>");
        String wrapper = System.getProperty("os.name", "").toLowerCase().contains("win") ? "mvnw.cmd" : "mvnw";
        Files.writeString(tmp.resolve(wrapper), "#!/bin/sh\n");

        CiService ci = new CiService(new AgentFlowProperties(), null, null);
        List<String> cmd = ci.resolveBuildCommand(tmp);

        assertTrue(cmd.get(0).endsWith(wrapper));
    }

    @Test
    void shouldRejectWorkspaceWithoutBuildFile(@TempDir Path tmp) {
        CiService ci = new CiService(new AgentFlowProperties(), null, null);
        assertThrows(IllegalStateException.class, () -> ci.resolveBuildCommand(tmp));
    }

    @Test
    void runProcessShouldCaptureOutputAndExitCode(@TempDir Path tmp) throws Exception {
        CiService ci = new CiService(new AgentFlowProperties(), null, null);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();

        CommandResult result = ci.runProcess(tmp, List.of(java, "-version"), 30);

        assertTrue(result.success(), "output: " + result.output());
        assertEquals(0, result.exitCode());
        assertTrue(result.output().toLowerCase().contains("version"));
        assertTrue(result.durationMs() >= 0);
    }

    @Test
    void runProcessShouldKillProcessOnTimeout() throws Exception {
        // 不用 @TempDir：Windows 下被强杀的子进程会短暂占用工作目录，导致 JUnit 自动清理失败
        Path dir = Path.of("target", "ci-timeout-" + System.nanoTime());
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("Sleep.java"),
                "public class Sleep { public static void main(String[] a) throws Exception { Thread.sleep(20000); } }");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();

        CiService ci = new CiService(new AgentFlowProperties(), null, null);
        CommandResult result = ci.runProcess(dir, List.of(java, "Sleep.java"), 1);

        assertTrue(result.timedOut());
        assertTrue(result.exitCode() != 0);
    }
}
