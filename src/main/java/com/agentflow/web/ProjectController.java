package com.agentflow.web;

import com.agentflow.domain.CiType;
import com.agentflow.domain.Project;
import com.agentflow.service.ProjectService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

/**
 * 项目管理接口。
 */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @GetMapping
    public List<Dtos.ProjectDto> list() {
        return projectService.list().stream().map(ProjectController::toDto).toList();
    }

    @PostMapping
    public Dtos.ProjectDto create(@RequestBody Dtos.CreateProjectRequest request) {
        CiType ciType = parseCiType(request.ciType());
        Project project = projectService.create(
                request.name(), request.description(), request.techStack(),
                request.remoteUrl(), request.remoteToken(), ciType, request.ciConfig());
        return toDto(project);
    }

    @GetMapping("/{id}")
    public Dtos.ProjectDto get(@PathVariable Long id) {
        return toDto(projectService.get(id));
    }

    @PutMapping("/{id}")
    public Dtos.ProjectDto update(@PathVariable Long id, @RequestBody Dtos.UpdateProjectRequest request) {
        CiType ciType = request.ciType() == null || request.ciType().isBlank() ? null : parseCiType(request.ciType());
        Project project = projectService.updateSettings(id, request.remoteUrl(), request.remoteToken(), ciType, request.ciConfig());
        return toDto(project);
    }

    private static CiType parseCiType(String value) {
        if (value == null || value.isBlank()) {
            return CiType.NONE;
        }
        try {
            return CiType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("无效的 CI 类型: " + value + "（可选 NONE / GITHUB_ACTIONS / GITLAB_CI / JENKINS）");
        }
    }

    private static Dtos.ProjectDto toDto(Project p) {
        return new Dtos.ProjectDto(
                p.getId(), p.getName(), p.getDescription(), p.getTechStack(), p.getRepoPath(),
                p.getRemoteUrl(), p.getRemoteToken() != null && !p.getRemoteToken().isBlank(),
                p.getDefaultBranch(), p.getCiType().name(), p.getCiConfig(), p.getCreatedAt(), p.getUpdatedAt());
    }
}
