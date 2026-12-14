package com.agentflow.pipeline;

import com.agentflow.cicd.CiService;
import com.agentflow.cicd.CiTriggerService;
import com.agentflow.common.NotFoundException;
import com.agentflow.domain.ApprovalMode;
import com.agentflow.domain.ApprovalRecord;
import com.agentflow.domain.Artifact;
import com.agentflow.domain.CiBuild;
import com.agentflow.domain.LogLevel;
import com.agentflow.domain.PipelineRun;
import com.agentflow.domain.Project;
import com.agentflow.domain.RunStatus;
import com.agentflow.domain.StageCode;
import com.agentflow.domain.StageExecution;
import com.agentflow.domain.StageStatus;
import com.agentflow.git.CommitInfo;
import com.agentflow.git.GitService;
import com.agentflow.repository.ApprovalRecordRepository;
import com.agentflow.repository.ArtifactRepository;
import com.agentflow.repository.CiBuildRepository;
import com.agentflow.repository.PipelineRunRepository;
import com.agentflow.repository.ProjectRepository;
import com.agentflow.repository.StageExecutionRepository;
import com.agentflow.service.ProjectService;
import com.agentflow.service.RunLogService;
import com.agentflow.service.WorkspaceFileService;
import com.agentflow.web.Dtos;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 流水线运行服务门面：创建运行、审批动作、详情查询、产物/文件/日志/git/CI 操作。
 */
@Service
public class PipelineService {

    private final PipelineRunRepository runRepository;
    private final StageExecutionRepository stageRepository;
    private final ArtifactRepository artifactRepository;
    private final ApprovalRecordRepository approvalRepository;
    private final CiBuildRepository ciBuildRepository;
    private final ProjectRepository projectRepository;
    private final ProjectService projectService;
    private final PipelineOrchestrator orchestrator;
    private final GitService gitService;
    private final WorkspaceFileService workspaceFileService;
    private final CiService ciService;
    private final CiTriggerService ciTriggerService;
    private final RunLogService runLogService;

    public PipelineService(PipelineRunRepository runRepository,
                           StageExecutionRepository stageRepository,
                           ArtifactRepository artifactRepository,
                           ApprovalRecordRepository approvalRepository,
                           CiBuildRepository ciBuildRepository,
                           ProjectRepository projectRepository,
                           ProjectService projectService,
                           PipelineOrchestrator orchestrator,
                           GitService gitService,
                           WorkspaceFileService workspaceFileService,
                           CiService ciService,
                           CiTriggerService ciTriggerService,
                           RunLogService runLogService) {
        this.runRepository = runRepository;
        this.stageRepository = stageRepository;
        this.artifactRepository = artifactRepository;
        this.approvalRepository = approvalRepository;
        this.ciBuildRepository = ciBuildRepository;
        this.projectRepository = projectRepository;
        this.projectService = projectService;
        this.orchestrator = orchestrator;
        this.gitService = gitService;
        this.workspaceFileService = workspaceFileService;
        this.ciService = ciService;
        this.ciTriggerService = ciTriggerService;
        this.runLogService = runLogService;
    }

    // ------------------------------------------------------------------ 创建运行

    public Dtos.RunDetailDto createRun(Long projectId, Dtos.CreateRunRequest request) {
        Project project = projectService.get(projectId);
        if (request == null || request.requirement() == null || request.requirement().isBlank()) {
            throw new IllegalArgumentException("需求描述不能为空");
        }
        String requirement = request.requirement().trim();
        if (requirement.length() > 50000) {
            throw new IllegalArgumentException("需求描述过长（最多 50000 字符）");
        }
        // 同一项目同一时间只允许一个活跃运行：项目共享一个 git 工作区，避免分支互相干扰
        for (PipelineRun existing : runRepository.findByProjectIdOrderByIdDesc(projectId)) {
            if (!existing.getStatus().isTerminal()) {
                throw new IllegalStateException("项目「" + project.getName() + "」已有进行中的流水线 #"
                        + existing.getId() + "（状态：" + existing.getStatus() + "），请等待完成或先取消");
            }
        }
        ApprovalMode mode = request.approvalMode() == null || request.approvalMode().isBlank()
                ? ApprovalMode.KEY_GATES
                : parseEnum(ApprovalMode.class, request.approvalMode(), "审批模式");

        PipelineRun run = new PipelineRun();
        run.setProjectId(projectId);
        run.setTitle(request.title() == null || request.title().isBlank()
                ? deriveTitle(requirement) : request.title().trim());
        run.setRequirement(requirement);
        run.setApprovalMode(mode);
        run.setStatus(RunStatus.PENDING);
        run = runRepository.save(run);
        run.setBranch("agentflow/run-" + run.getId());
        run = runRepository.save(run);
        final Long runId = run.getId();

        for (StageCode code : StageCode.values()) {
            StageExecution stage = new StageExecution();
            stage.setRunId(runId);
            stage.setStageCode(code);
            stage.setOrderIndex(code.order());
            stage.setStatus(StageStatus.PENDING);
            stageRepository.save(stage);
        }

        // 在项目仓库上从默认分支切出本次运行独占的分支
        Path workspace = projectService.workspaceOf(project);
        try {
            gitService.checkout(workspace, project.getDefaultBranch());
            gitService.createAndCheckoutBranch(workspace, run.getBranch());
        } catch (RuntimeException e) {
            run.setStatus(RunStatus.FAILED);
            run.setErrorMessage("创建运行分支失败：" + e.getMessage());
            runRepository.save(run);
            throw e;
        }
        runLogService.log(runId, null, LogLevel.INFO, "创建流水线运行 #" + runId + "：" + run.getTitle()
                + "（审批模式：" + mode.getLabel() + "）");
        runLogService.log(runId, null, LogLevel.INFO, "已从 " + project.getDefaultBranch()
                + " 创建并切换到运行分支 " + run.getBranch());

        orchestrator.start(runId);
        return getRunDetail(runId);
    }

    // ------------------------------------------------------------------ 审批 / 控制

    public Dtos.RunDetailDto approve(Long runId, String comment) {
        orchestrator.approve(runId, comment);
        return getRunDetail(runId);
    }

    public Dtos.RunDetailDto reject(Long runId, String feedback) {
        orchestrator.reject(runId, feedback);
        return getRunDetail(runId);
    }

    public Dtos.RunDetailDto cancel(Long runId) {
        orchestrator.cancel(runId);
        return getRunDetail(runId);
    }

    public Dtos.RunDetailDto retry(Long runId) {
        orchestrator.retry(runId);
        return getRunDetail(runId);
    }

    // ------------------------------------------------------------------ 查询

    public List<Dtos.RunSummaryDto> listRuns(Long projectId) {
        List<PipelineRun> runs = projectId == null
                ? runRepository.findAllByOrderByIdDesc()
                : runRepository.findByProjectIdOrderByIdDesc(projectId);
        List<Dtos.RunSummaryDto> result = new ArrayList<>();
        for (PipelineRun run : runs) {
            List<Dtos.StageBriefDto> briefs = stageRepository.findByRunIdOrderByOrderIndexAsc(run.getId()).stream()
                    .map(s -> new Dtos.StageBriefDto(s.getStageCode().name(), s.getStageCode().getLabel(), s.getStatus().name()))
                    .toList();
            result.add(new Dtos.RunSummaryDto(
                    run.getId(), run.getProjectId(), run.getTitle(), run.getStatus().name(),
                    run.getApprovalMode().name(), run.getBranch(),
                    run.getCurrentStage() == null ? null : run.getCurrentStage().name(),
                    run.getCurrentStage() == null ? null : run.getCurrentStage().getLabel(),
                    run.getErrorMessage(), run.getCreatedAt(), run.getUpdatedAt(), run.getFinishedAt(), briefs));
        }
        return result;
    }

    public Dtos.RunDetailDto getRunDetail(Long runId) {
        PipelineRun run = requireRun(runId);
        Project project = projectRepository.findById(run.getProjectId()).orElse(null);
        List<StageExecution> stages = stageRepository.findByRunIdOrderByOrderIndexAsc(runId);
        List<ApprovalRecord> approvals = approvalRepository.findByRunIdOrderByIdAsc(runId);
        List<Artifact> artifacts = latestArtifacts(runId);
        List<CiBuild> builds = ciBuildRepository.findByRunIdOrderByIdDesc(runId);

        List<Dtos.StageDto> stageDtos = stages.stream().map(this::toStageDto).toList();
        List<Dtos.ApprovalDto> approvalDtos = approvals.stream().map(a -> new Dtos.ApprovalDto(
                a.getId(),
                a.getStageCode().name(), a.getStageCode().getLabel(),
                a.getNextStage() == null ? null : a.getNextStage().name(),
                a.getNextStage() == null ? null : a.getNextStage().getLabel(),
                a.getDecision(), a.getComment(), a.getCreatedAt())).toList();
        List<Dtos.ArtifactDto> artifactDtos = artifacts.stream().map(a -> new Dtos.ArtifactDto(
                a.getId(), a.getStageCode().name(), a.getStageCode().getLabel(), a.getPath(),
                a.getSize(), a.getAttempt(), a.getCreatedAt())).toList();

        Dtos.PendingApprovalDto pending = null;
        if (run.getStatus() == RunStatus.WAITING_APPROVAL && run.getCurrentStage() != null) {
            int idx = -1;
            for (int i = 0; i < stages.size(); i++) {
                if (stages.get(i).getStageCode() == run.getCurrentStage()) {
                    idx = i;
                    break;
                }
            }
            if (idx > 0) {
                StageExecution prev = stages.get(idx - 1);
                pending = new Dtos.PendingApprovalDto(
                        prev.getStageCode().name(), prev.getStageCode().getLabel(),
                        run.getCurrentStage().name(), run.getCurrentStage().getLabel(),
                        prev.getSummary(), prev.getAttempt());
            }
        }
        Dtos.CiBuildDto latestBuild = builds.isEmpty() ? null : toCiDto(builds.get(0));

        return new Dtos.RunDetailDto(
                run.getId(), run.getProjectId(), project == null ? "(已删除项目)" : project.getName(),
                run.getTitle(), run.getRequirement(),
                run.getApprovalMode().name(), run.getApprovalMode().getLabel(),
                run.getBranch(), run.getStatus().name(),
                run.getCurrentStage() == null ? null : run.getCurrentStage().name(),
                run.getCurrentStage() == null ? null : run.getCurrentStage().getLabel(),
                run.getErrorMessage(), run.getCreatedAt(), run.getUpdatedAt(), run.getFinishedAt(),
                stageDtos, approvalDtos, artifactDtos, pending, latestBuild);
    }

    public List<Dtos.LogDto> listLogs(Long runId, long afterId) {
        requireRun(runId);
        return runLogService.listAfter(runId, afterId).stream()
                .map(l -> new Dtos.LogDto(l.getId(),
                        l.getStageCode() == null ? null : l.getStageCode().name(),
                        l.getStageCode() == null ? null : l.getStageCode().getLabel(),
                        l.getLevel().name(), l.getMessage(), l.getCreatedAt()))
                .toList();
    }

    public List<Dtos.ArtifactDto> listArtifacts(Long runId) {
        requireRun(runId);
        return latestArtifacts(runId).stream().map(a -> new Dtos.ArtifactDto(
                a.getId(), a.getStageCode().name(), a.getStageCode().getLabel(), a.getPath(),
                a.getSize(), a.getAttempt(), a.getCreatedAt())).toList();
    }

    public Dtos.ArtifactContentDto getArtifactContent(Long artifactId) {
        Artifact a = artifactRepository.findById(artifactId)
                .orElseThrow(() -> new NotFoundException("产物不存在: " + artifactId));
        return new Dtos.ArtifactContentDto(a.getId(), a.getStageCode().name(), a.getPath(), a.getContent(), a.getAttempt());
    }

    public List<Dtos.WorkspaceFileDto> listWorkspaceFiles(Long runId) {
        PipelineRun run = requireRun(runId);
        Path workspace = workspaceOf(run);
        List<Dtos.WorkspaceFileDto> result = new ArrayList<>();
        for (String rel : workspaceFileService.listFiles(workspace)) {
            long size = 0;
            try {
                size = Files.size(workspace.resolve(rel));
            } catch (IOException ignored) {
                // ignore
            }
            result.add(new Dtos.WorkspaceFileDto(rel, size));
        }
        return result;
    }

    public Dtos.FileContentDto readWorkspaceFile(Long runId, String path) {
        PipelineRun run = requireRun(runId);
        String content = workspaceFileService.readFile(workspaceOf(run), path);
        return new Dtos.FileContentDto(path, content);
    }

    // ------------------------------------------------------------------ git

    public List<Dtos.CommitDto> listCommits(Long runId) {
        PipelineRun run = requireRun(runId);
        Path workspace = workspaceOf(run);
        List<Dtos.CommitDto> result = new ArrayList<>();
        for (CommitInfo c : gitService.log(workspace, "refs/heads/" + run.getBranch(), 100)) {
            result.add(new Dtos.CommitDto(c.id(), c.shortId(), c.message(), c.author(), c.timestamp()));
        }
        return result;
    }

    public String gitDiff(Long runId, String fromRef, String toRef) {
        if (fromRef == null || fromRef.isBlank() || toRef == null || toRef.isBlank()) {
            throw new IllegalArgumentException("from 与 to 均不能为空（git 引用，例如 HEAD~1 与 HEAD）");
        }
        PipelineRun run = requireRun(runId);
        return gitService.diff(workspaceOf(run), fromRef.trim(), toRef.trim());
    }

    public String pushBranch(Long runId) {
        PipelineRun run = requireRun(runId);
        Project project = projectService.get(run.getProjectId());
        Path workspace = projectService.workspaceOf(project);
        String current = gitService.currentBranch(workspace);
        if (!run.getBranch().equals(current)) {
            ensureNoActiveRun(project.getId());
            gitService.checkout(workspace, run.getBranch());
        }
        String result = gitService.push(workspace, project.getRemoteUrl(), project.getRemoteToken());
        runLogService.log(runId, null, LogLevel.SUCCESS, "⬆ 已推送分支 " + run.getBranch() + "：" + result);
        return "推送成功：" + result;
    }

    // ------------------------------------------------------------------ CI

    public Dtos.CiBuildDto startLocalBuild(Long runId) {
        PipelineRun run = requireRun(runId);
        if (run.getStatus() == RunStatus.PENDING || run.getStatus() == RunStatus.RUNNING) {
            throw new IllegalStateException("流水线正在执行中，请等待当前阶段完成后再触发构建");
        }
        Project project = projectService.get(run.getProjectId());
        Path workspace = projectService.workspaceOf(project);
        ensureOnRunBranch(run, workspace);
        CiBuild build = ciService.startLocalBuild(run, workspace);
        runLogService.log(runId, null, LogLevel.INFO, "触发本地 CI 构建 #" + build.getId() + "（" + build.getCommand() + "）");
        return toCiDto(build);
    }

    public Dtos.CiBuildDto triggerRemoteCi(Long runId) {
        PipelineRun run = requireRun(runId);
        Project project = projectService.get(run.getProjectId());
        CiBuild build = ciTriggerService.trigger(run, project);
        runLogService.log(runId, null, build.getStatus().name().equals("SUCCESS") ? LogLevel.SUCCESS : LogLevel.ERROR,
                "触发远程 CI（" + build.getTrigger() + "）→ " + build.getStatus() + "：" + build.getOutput());
        return toCiDto(build);
    }

    public List<Dtos.CiBuildDto> listBuilds(Long runId) {
        requireRun(runId);
        return ciBuildRepository.findByRunIdOrderByIdDesc(runId).stream().map(this::toCiDto).toList();
    }

    // ------------------------------------------------------------------ 内部辅助

    private void ensureNoActiveRun(Long projectId) {
        for (PipelineRun r : runRepository.findByProjectIdOrderByIdDesc(projectId)) {
            if (!r.getStatus().isTerminal()) {
                throw new IllegalStateException("项目当前有进行中的流水线 #" + r.getId() + "，暂不能切换工作区分支");
            }
        }
    }

    private void ensureOnRunBranch(PipelineRun run, Path workspace) {
        String current = gitService.currentBranch(workspace);
        if (!run.getBranch().equals(current)) {
            ensureNoActiveRun(run.getProjectId());
            gitService.checkout(workspace, run.getBranch());
        }
    }

    private Path workspaceOf(PipelineRun run) {
        Project project = projectService.get(run.getProjectId());
        return projectService.workspaceOf(project);
    }

    private PipelineRun requireRun(Long runId) {
        return runRepository.findById(runId)
                .orElseThrow(() -> new NotFoundException("流水线运行不存在: " + runId));
    }

    /** 同一 (阶段, 路径) 只保留最新一次产物 */
    private List<Artifact> latestArtifacts(Long runId) {
        List<Artifact> all = artifactRepository.findByRunIdOrderByIdAsc(runId);
        Map<String, Artifact> latest = new LinkedHashMap<>();
        for (Artifact a : all) {
            latest.put(a.getStageCode().name() + "|" + a.getPath(), a);
        }
        List<Artifact> result = new ArrayList<>(latest.values());
        result.sort(Comparator.comparingInt((Artifact a) -> a.getStageCode().order()).thenComparing(Artifact::getPath));
        return result;
    }

    private Dtos.StageDto toStageDto(StageExecution s) {
        return new Dtos.StageDto(s.getId(), s.getStageCode().name(), s.getStageCode().getLabel(),
                s.getStageCode().getRole(), s.getStageCode().getRoleZh(), s.getStatus().name(),
                s.getAttempt(), s.getSummary(), s.getCommitId(), s.getFeedback(), s.getErrorMessage(),
                s.getStartedAt(), s.getFinishedAt(), s.getOrderIndex());
    }

    private Dtos.CiBuildDto toCiDto(CiBuild b) {
        return new Dtos.CiBuildDto(b.getId(), b.getRunId(), b.getTrigger(), b.getCommand(), b.getStatus().name(),
                b.getExitCode(), b.getOutput(), b.getStartedAt(), b.getFinishedAt());
    }

    private static String deriveTitle(String requirement) {
        String firstLine = requirement.lines().map(String::trim).filter(s -> !s.isEmpty()).findFirst().orElse("未命名需求");
        return firstLine.length() <= 40 ? firstLine : firstLine.substring(0, 40) + "…";
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String label) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw new IllegalArgumentException("无效的" + label + ": " + value);
        }
    }
}
