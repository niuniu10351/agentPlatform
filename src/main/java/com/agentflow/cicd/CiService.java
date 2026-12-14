package com.agentflow.cicd;

import com.agentflow.config.AgentFlowProperties;
import com.agentflow.domain.CiBuild;
import com.agentflow.domain.CiBuildStatus;
import com.agentflow.domain.PipelineRun;
import com.agentflow.repository.CiBuildRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * 本地 CI：在流水线对应的工作区里执行 Maven 构建/测试（mvn test），记录输出与结果。
 */
@Service
public class CiService {

    private static final Logger log = LoggerFactory.getLogger(CiService.class);
    private static final int MAX_CAPTURE_CHARS = 2 * 1024 * 1024;
    private static final int MAX_SAVED_CHARS = 400_000;

    private final AgentFlowProperties properties;
    private final CiBuildRepository ciBuildRepository;
    private final Executor ciExecutor;

    public CiService(AgentFlowProperties properties, CiBuildRepository ciBuildRepository,
                     @Qualifier("ciExecutor") Executor ciExecutor) {
        this.properties = properties;
        this.ciBuildRepository = ciBuildRepository;
        this.ciExecutor = ciExecutor;
    }

    /**
     * 异步启动一次本地构建，立即返回 RUNNING 状态的构建记录。
     */
    public CiBuild startLocalBuild(PipelineRun run, Path workspace) {
        if (!properties.getCi().isEnabled()) {
            throw new IllegalStateException("本地构建已禁用（agentflow.ci.enabled=false）");
        }
        List<String> command = resolveBuildCommand(workspace);

        CiBuild build = new CiBuild();
        build.setRunId(run.getId());
        build.setProjectId(run.getProjectId());
        build.setTrigger("LOCAL");
        build.setCommand(String.join(" ", command));
        build.setStatus(CiBuildStatus.RUNNING);
        build.setStartedAt(Instant.now());
        build = ciBuildRepository.save(build);

        final Long buildId = build.getId();
        ciExecutor.execute(() -> executeLocalBuild(buildId, workspace, command));
        return build;
    }

    /** 根据工作区内容决定构建命令（当前支持 Maven / Gradle 项目） */
    List<String> resolveBuildCommand(Path workspace) {
        String mvn = properties.getCi().getMvnCommand();
        if (mvn == null || mvn.isBlank()) {
            mvn = "mvn";
        }
        boolean windows = isWindows();
        if (Files.isRegularFile(workspace.resolve("pom.xml"))) {
            List<String> cmd = new ArrayList<>();
            Path mvnw = workspace.resolve(windows ? "mvnw.cmd" : "mvnw");
            if (Files.isRegularFile(mvnw)) {
                cmd.add(mvnw.toAbsolutePath().toString());
            } else {
                cmd.add(mvn);
            }
            cmd.add("-B");
            cmd.add("-ntp");
            cmd.add("test");
            return cmd;
        }
        if (Files.isRegularFile(workspace.resolve("build.gradle")) || Files.isRegularFile(workspace.resolve("build.gradle.kts"))) {
            List<String> cmd = new ArrayList<>();
            Path gradlew = workspace.resolve(windows ? "gradlew.bat" : "gradlew");
            cmd.add(Files.isRegularFile(gradlew) ? gradlew.toAbsolutePath().toString() : "gradle");
            cmd.add("test");
            return cmd;
        }
        throw new IllegalStateException("工作区未找到可构建的项目（pom.xml / build.gradle），无法执行本地构建");
    }

    private void executeLocalBuild(Long buildId, Path workspace, List<String> command) {
        CiBuild build = ciBuildRepository.findById(buildId).orElse(null);
        if (build == null) {
            return;
        }
        try {
            CommandResult result = runProcess(workspace, command, properties.getCi().getTimeoutSeconds());
            StringBuilder out = new StringBuilder();
            if (result.timedOut()) {
                out.append("[TIMEOUT] 构建超过 ").append(properties.getCi().getTimeoutSeconds()).append(" 秒被终止\n");
            }
            out.append(result.output());
            out.append("\n[AgentFlow] exitCode=").append(result.exitCode())
                    .append(", duration=").append(result.durationMs()).append("ms\n");
            build.setExitCode(result.exitCode());
            build.setOutput(truncate(out.toString(), MAX_SAVED_CHARS));
            build.setStatus(result.success() ? CiBuildStatus.SUCCESS : CiBuildStatus.FAILED);
        } catch (Exception e) {
            log.warn("本地构建执行异常 buildId={}: {}", buildId, e.getMessage());
            build.setStatus(CiBuildStatus.ERROR);
            build.setOutput("构建执行异常: " + e.getMessage());
        }
        build.setFinishedAt(Instant.now());
        ciBuildRepository.save(build);
    }

    /**
     * 在指定工作目录执行命令并捕获输出（带超时）。命令来自平台配置，不接受用户输入。
     */
    public CommandResult runProcess(Path workdir, List<String> rawCommand, int timeoutSeconds)
            throws IOException, InterruptedException {
        List<String> command = wrapForOs(rawCommand);
        long start = System.currentTimeMillis();

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(workdir.toFile());
        pb.redirectErrorStream(true);

        String javaHome = properties.getCi().getJavaHome();
        if (javaHome != null && !javaHome.isBlank()) {
            pb.environment().put("JAVA_HOME", javaHome);
            String path = pb.environment().getOrDefault("PATH", "");
            pb.environment().put("PATH", javaHome + File.separator + "bin" + File.pathSeparator + path);
        }

        Process process = pb.start();
        try {
            process.getOutputStream().close();
        } catch (IOException ignored) {
            // ignore
        }

        StringBuilder output = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (output.length() < MAX_CAPTURE_CHARS) {
                        output.append(line).append('\n');
                    }
                }
            } catch (IOException ignored) {
                // 进程结束/被终止时可能抛异常
            }
        }, "ci-output-reader");
        reader.setDaemon(true);
        reader.start();

        boolean finished = process.waitFor(Math.max(1, timeoutSeconds), TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            process.waitFor(5, TimeUnit.SECONDS);
        }
        reader.join(3000);

        long duration = System.currentTimeMillis() - start;
        int exit = finished ? process.exitValue() : -1;
        return new CommandResult(exit, output.toString(), duration, !finished, String.join(" ", rawCommand));
    }

    /** Windows 下 .cmd/.bat 以及不带扩展名的命令需要通过 cmd.exe /c 启动 */
    private List<String> wrapForOs(List<String> command) {
        if (!isWindows() || command.isEmpty()) {
            return command;
        }
        String first = command.get(0).toLowerCase(Locale.ROOT);
        if (first.endsWith(".exe")) {
            return command;
        }
        List<String> wrapped = new ArrayList<>(command.size() + 2);
        wrapped.add("cmd.exe");
        wrapped.add("/c");
        wrapped.addAll(command);
        return wrapped;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "\n... [输出过长已截断]";
    }
}
