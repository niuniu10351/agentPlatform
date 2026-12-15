package com.agentflow.service;

import com.agentflow.common.NotFoundException;
import com.agentflow.config.AgentFlowProperties;
import com.agentflow.domain.CiType;
import com.agentflow.domain.Project;
import com.agentflow.git.GitService;
import com.agentflow.repository.ProjectRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 项目管理：创建项目即初始化一个受平台管理的 git 仓库（或克隆已有远程仓库）。
 */
@Service
public class ProjectService {

    private static final Logger log = LoggerFactory.getLogger(ProjectService.class);

    private static final String GITIGNORE = """
            # build output
            target/
            build/
            out/
            *.class

            # IDE
            .idea/
            *.iml
            .vscode/

            # OS
            .DS_Store
            Thumbs.db
            """;

    private final ProjectRepository projectRepository;
    private final GitService gitService;
    private final AgentFlowProperties properties;

    public ProjectService(ProjectRepository projectRepository, GitService gitService, AgentFlowProperties properties) {
        this.projectRepository = projectRepository;
        this.gitService = gitService;
        this.properties = properties;
    }

    public List<Project> list() {
        return projectRepository.findAllByOrderByUpdatedAtDesc();
    }

    public Project get(Long id) {
        return projectRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("项目不存在: " + id));
    }

    public Project create(String name, String description, String techStack,
                          String remoteUrl, String remoteToken, CiType ciType, String ciConfig) {
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty()) {
            throw new IllegalArgumentException("项目名称不能为空");
        }
        if (trimmedName.length() > 100) {
            throw new IllegalArgumentException("项目名称过长（最多 100 字符）");
        }
        if (projectRepository.existsByNameIgnoreCase(trimmedName)) {
            throw new IllegalArgumentException("项目名称已存在: " + trimmedName);
        }

        Project project = new Project();
        project.setName(trimmedName);
        project.setDescription(description == null ? "" : description.trim());
        String normalizedTechStack = techStack == null ? "" : techStack.trim();
        if (normalizedTechStack.length() > 500) {
            throw new IllegalArgumentException("技术栈约束过长（最多 500 字符）");
        }
        project.setTechStack(normalizedTechStack.isEmpty() ? null : normalizedTechStack);
        project.setRemoteUrl(blankToNull(remoteUrl));
        project.setRemoteToken(blankToNull(remoteToken));
        project.setCiType(ciType == null ? CiType.NONE : ciType);
        project.setCiConfig(blankToNull(ciConfig));
        project.setDefaultBranch("main");
        project = projectRepository.save(project);

        String repoPath = "projects/p" + project.getId();
        Path dir = properties.workspacePath().resolve(repoPath).normalize();
        try {
            if (project.getRemoteUrl() != null) {
                gitService.cloneRepository(dir, project.getRemoteUrl(), project.getRemoteToken());
                project.setDefaultBranch(gitService.currentBranch(dir));
            } else {
                gitService.initRepository(dir, project.getDefaultBranch());
                writeScaffold(dir, project);
                gitService.commitAll(dir, "chore: initialize project " + project.getName() + " by AgentFlow",
                        properties.getGit().getAuthorName(), properties.getGit().getAuthorEmail());
            }
            project.setRepoPath(repoPath);
            return projectRepository.save(project);
        } catch (RuntimeException e) {
            log.warn("创建项目仓库失败，回滚项目记录 name={}: {}", trimmedName, e.getMessage());
            projectRepository.delete(project);
            cleanupQuietly(dir);
            throw new IllegalArgumentException("创建项目仓库失败: " + e.getMessage(), e);
        }
    }

    /** 更新项目的远程仓库 / CI 配置 */
    public Project updateSettings(Long id, String remoteUrl, String remoteToken, CiType ciType, String ciConfig) {
        Project project = get(id);
        if (remoteUrl != null) {
            project.setRemoteUrl(blankToNull(remoteUrl));
        }
        if (remoteToken != null) {
            project.setRemoteToken(blankToNull(remoteToken));
        }
        if (ciType != null) {
            project.setCiType(ciType);
        }
        if (ciConfig != null) {
            project.setCiConfig(blankToNull(ciConfig));
        }
        return projectRepository.save(project);
    }

    /** 项目工作区绝对路径 */
    public Path workspaceOf(Project project) {
        if (project.getRepoPath() == null || project.getRepoPath().isBlank()) {
            throw new IllegalStateException("项目仓库尚未初始化: " + project.getName());
        }
        Path base = properties.workspacePath();
        Path dir = base.resolve(project.getRepoPath()).normalize();
        if (!dir.startsWith(base)) {
            throw new IllegalStateException("非法的项目仓库路径: " + project.getRepoPath());
        }
        return dir;
    }

    private void writeScaffold(Path dir, Project project) {
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(".gitignore"), GITIGNORE, StandardCharsets.UTF_8);
            String readme = "# " + project.getName() + "\n\n"
                    + (project.getDescription().isBlank() ? "" : project.getDescription() + "\n\n")
                    + (project.getTechStack() == null ? "" : "- 技术栈约束：" + project.getTechStack() + "\n")
                    + "- 本仓库由 AgentFlow 多 Agent 研发协作平台初始化，流水线各阶段的文档与代码将提交到独立分支。\n";
            Files.writeString(dir.resolve("README.md"), readme, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("写入项目骨架文件失败: " + e.getMessage(), e);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private void cleanupQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }
}
