package com.agentflow.web;

import com.agentflow.pipeline.PipelineService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 流水线运行相关接口：创建运行、详情/日志/产物/文件、审批动作、git、CI。
 */
@RestController
@RequestMapping("/api")
public class RunController {

    private final PipelineService pipelineService;

    public RunController(PipelineService pipelineService) {
        this.pipelineService = pipelineService;
    }

    // ------------------------------------------------------------------ 运行

    @GetMapping("/runs")
    public List<Dtos.RunSummaryDto> listRuns(@RequestParam(required = false) Long projectId) {
        return pipelineService.listRuns(projectId);
    }

    @GetMapping("/projects/{projectId}/runs")
    public List<Dtos.RunSummaryDto> listProjectRuns(@PathVariable Long projectId) {
        return pipelineService.listRuns(projectId);
    }

    @PostMapping("/projects/{projectId}/runs")
    public Dtos.RunDetailDto createRun(@PathVariable Long projectId, @RequestBody Dtos.CreateRunRequest request) {
        return pipelineService.createRun(projectId, request);
    }

    @GetMapping("/runs/{id}")
    public Dtos.RunDetailDto getRun(@PathVariable Long id) {
        return pipelineService.getRunDetail(id);
    }

    @GetMapping("/runs/{id}/logs")
    public List<Dtos.LogDto> logs(@PathVariable Long id, @RequestParam(defaultValue = "0") long afterId) {
        return pipelineService.listLogs(id, afterId);
    }

    @GetMapping("/runs/{id}/artifacts")
    public List<Dtos.ArtifactDto> artifacts(@PathVariable Long id) {
        return pipelineService.listArtifacts(id);
    }

    @GetMapping("/artifacts/{artifactId}")
    public Dtos.ArtifactContentDto artifactContent(@PathVariable Long artifactId) {
        return pipelineService.getArtifactContent(artifactId);
    }

    @GetMapping("/runs/{id}/files")
    public List<Dtos.WorkspaceFileDto> workspaceFiles(@PathVariable Long id) {
        return pipelineService.listWorkspaceFiles(id);
    }

    @GetMapping("/runs/{id}/files/content")
    public Dtos.FileContentDto workspaceFileContent(@PathVariable Long id, @RequestParam String path) {
        return pipelineService.readWorkspaceFile(id, path);
    }

    // ------------------------------------------------------------------ 审批 / 控制

    @PostMapping("/runs/{id}/approve")
    public Dtos.RunDetailDto approve(@PathVariable Long id,
                                     @RequestBody(required = false) Dtos.ApproveRequest request) {
        return pipelineService.approve(id, request == null ? null : request.comment());
    }

    @PostMapping("/runs/{id}/reject")
    public Dtos.RunDetailDto reject(@PathVariable Long id, @RequestBody Dtos.RejectRequest request) {
        return pipelineService.reject(id, request == null ? null : request.feedback());
    }

    @PostMapping("/runs/{id}/cancel")
    public Dtos.RunDetailDto cancel(@PathVariable Long id) {
        return pipelineService.cancel(id);
    }

    @PostMapping("/runs/{id}/retry")
    public Dtos.RunDetailDto retry(@PathVariable Long id) {
        return pipelineService.retry(id);
    }

    // ------------------------------------------------------------------ git

    @GetMapping("/runs/{id}/git/commits")
    public List<Dtos.CommitDto> commits(@PathVariable Long id) {
        return pipelineService.listCommits(id);
    }

    @GetMapping("/runs/{id}/git/diff")
    public Map<String, String> diff(@PathVariable Long id,
                                    @RequestParam String from,
                                    @RequestParam String to) {
        return Map.of("diff", pipelineService.gitDiff(id, from, to));
    }

    @PostMapping("/runs/{id}/push")
    public Dtos.ActionResponse push(@PathVariable Long id) {
        return new Dtos.ActionResponse(pipelineService.pushBranch(id));
    }

    // ------------------------------------------------------------------ CI

    @PostMapping("/runs/{id}/ci/build")
    public Dtos.CiBuildDto startLocalBuild(@PathVariable Long id) {
        return pipelineService.startLocalBuild(id);
    }

    @PostMapping("/runs/{id}/ci/trigger")
    public Dtos.CiBuildDto triggerRemoteCi(@PathVariable Long id) {
        return pipelineService.triggerRemoteCi(id);
    }

    @GetMapping("/runs/{id}/ci/builds")
    public List<Dtos.CiBuildDto> builds(@PathVariable Long id) {
        return pipelineService.listBuilds(id);
    }
}
