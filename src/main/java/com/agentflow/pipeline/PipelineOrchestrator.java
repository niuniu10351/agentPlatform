package com.agentflow.pipeline;

import com.agentflow.agent.Agent;
import com.agentflow.agent.AgentContext;
import com.agentflow.agent.AgentRegistry;
import com.agentflow.agent.AgentResult;
import com.agentflow.agent.ContextAssembler;
import com.agentflow.agent.LogSink;
import com.agentflow.common.NotFoundException;
import com.agentflow.config.AgentFlowProperties;
import com.agentflow.domain.ApprovalRecord;
import com.agentflow.domain.Artifact;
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
import com.agentflow.repository.PipelineRunRepository;
import com.agentflow.repository.StageExecutionRepository;
import com.agentflow.service.ProjectService;
import com.agentflow.service.RunLogService;
import com.agentflow.service.WorkspaceFileService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * 流水线编排引擎。
 *
 * <p>状态机：PENDING → RUNNING ⇄ WAITING_APPROVAL → COMPLETED / FAILED / CANCELLED</p>
 * <ul>
 *   <li>顺序驱动六个阶段 Agent；每个阶段产物写入项目工作区并自动 git commit 到运行分支</li>
 *   <li>阶段完成后按审批策略（ApprovalMode）决定继续执行还是暂停等待人工审批</li>
 *   <li>审批通过 → 进入下一阶段；审批打回 → 携带修改意见返工上一阶段</li>
 *   <li>阶段失败 → run 置为 FAILED，可重试该阶段</li>
 * </ul>
 * 同一 run 的任意时刻最多只有一个工作线程持有其运行锁。
 */
@Service
public class PipelineOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(PipelineOrchestrator.class);

    private final PipelineRunRepository runRepository;
    private final StageExecutionRepository stageRepository;
    private final ArtifactRepository artifactRepository;
    private final ApprovalRecordRepository approvalRepository;
    private final ProjectService projectService;
    private final AgentRegistry agentRegistry;
    private final ContextAssembler contextAssembler;
    private final WorkspaceFileService workspaceFileService;
    private final GitService gitService;
    private final RunLogService runLogService;
    private final AgentFlowProperties properties;
    private final Executor executor;

    /** 每个 run 一把锁：串行化状态流转 */
    private final ConcurrentHashMap<Long, Object> runLocks = new ConcurrentHashMap<>();
    /** 运行中收到取消请求的 run（在当前阶段结束后的边界生效） */
    private final Set<Long> cancelRequests = ConcurrentHashMap.newKeySet();

    public PipelineOrchestrator(PipelineRunRepository runRepository,
                                StageExecutionRepository stageRepository,
                                ArtifactRepository artifactRepository,
                                ApprovalRecordRepository approvalRepository,
                                ProjectService projectService,
                                AgentRegistry agentRegistry,
                                ContextAssembler contextAssembler,
                                WorkspaceFileService workspaceFileService,
                                GitService gitService,
                                RunLogService runLogService,
                                AgentFlowProperties properties,
                                @Qualifier("pipelineExecutor") Executor executor) {
        this.runRepository = runRepository;
        this.stageRepository = stageRepository;
        this.artifactRepository = artifactRepository;
        this.approvalRepository = approvalRepository;
        this.projectService = projectService;
        this.agentRegistry = agentRegistry;
        this.contextAssembler = contextAssembler;
        this.workspaceFileService = workspaceFileService;
        this.gitService = gitService;
        this.runLogService = runLogService;
        this.properties = properties;
        this.executor = executor;
    }

    // ------------------------------------------------------------------ 对外动作

    /** 启动一个新建的 run（从第一个阶段开始） */
    public void start(Long runId) {
        schedule(runId, 0);
    }

    /** 审批通过：从当前待进入的阶段继续执行 */
    public void approve(Long runId, String comment) {
        int nextIndex;
        synchronized (lockOf(runId)) {
            PipelineRun run = requireRun(runId);
            if (run.getStatus() != RunStatus.WAITING_APPROVAL) {
                throw new IllegalStateException("当前状态（" + run.getStatus() + "）不支持审批通过");
            }
            List<StageExecution> stages = stageRepository.findByRunIdOrderByOrderIndexAsc(runId);
            int nextIdx = indexOf(stages, run.getCurrentStage());
            if (nextIdx <= 0) {
                throw new IllegalStateException("审批状态异常：找不到待进入的阶段");
            }
            StageExecution prev = stages.get(nextIdx - 1);
            saveApproval(runId, prev.getStageCode(), run.getCurrentStage(), "APPROVED", comment);
            run.setStatus(RunStatus.RUNNING);
            run.setUpdatedAt(Instant.now());
            runRepository.save(run);
            runLogService.log(runId, null, LogLevel.SUCCESS, "✅ 审批通过「" + prev.getStageCode().getLabel() + "」"
                    + (comment == null || comment.isBlank() ? "" : "，审批意见：" + comment.trim())
                    + "，继续执行「" + run.getCurrentStage().getLabel() + "」");
            nextIndex = nextIdx;
        }
        schedule(runId, nextIndex);
    }

    /** 审批打回：携带修改意见返工上一阶段 */
    public void reject(Long runId, String feedback) {
        if (feedback == null || feedback.isBlank()) {
            throw new IllegalArgumentException("打回重做必须填写修改意见");
        }
        int prevIndex;
        synchronized (lockOf(runId)) {
            PipelineRun run = requireRun(runId);
            if (run.getStatus() != RunStatus.WAITING_APPROVAL) {
                throw new IllegalStateException("当前状态（" + run.getStatus() + "）不支持打回重做");
            }
            List<StageExecution> stages = stageRepository.findByRunIdOrderByOrderIndexAsc(runId);
            int nextIdx = indexOf(stages, run.getCurrentStage());
            if (nextIdx <= 0) {
                throw new IllegalStateException("审批状态异常：找不到待进入的阶段");
            }
            StageExecution prev = stages.get(nextIdx - 1);
            saveApproval(runId, prev.getStageCode(), run.getCurrentStage(), "REJECTED", feedback);

            prev.setFeedback(feedback.trim());
            prev.setStatus(StageStatus.PENDING);
            prev.setStartedAt(null);
            prev.setFinishedAt(null);
            prev.setErrorMessage(null);
            stageRepository.save(prev);

            run.setStatus(RunStatus.PENDING);
            run.setCurrentStage(prev.getStageCode());
            run.setUpdatedAt(Instant.now());
            runRepository.save(run);
            runLogService.log(runId, prev.getStageCode(), LogLevel.WARN,
                    "↩ 审批打回「" + prev.getStageCode().getLabel() + "」，按意见返工：" + feedback.trim());
            prevIndex = nextIdx - 1;
        }
        schedule(runId, prevIndex);
    }

    /** 取消：PENDING / WAITING_APPROVAL 立即取消；RUNNING 在当前阶段结束后生效 */
    public void cancel(Long runId) {
        PipelineRun run = requireRun(runId);
        if (run.getStatus().isTerminal()) {
            throw new IllegalStateException("流水线已结束，无法取消");
        }
        if (run.getStatus() == RunStatus.RUNNING) {
            cancelRequests.add(runId);
            runLogService.log(runId, null, LogLevel.WARN, "⏹ 已请求取消：当前阶段结束后停止");
            return;
        }
        synchronized (lockOf(runId)) {
            PipelineRun fresh = requireRun(runId);
            if (fresh.getStatus().isTerminal()) {
                throw new IllegalStateException("流水线已结束，无法取消");
            }
            if (fresh.getStatus() == RunStatus.RUNNING) {
                cancelRequests.add(runId);
                runLogService.log(runId, null, LogLevel.WARN, "⏹ 已请求取消：当前阶段结束后停止");
                return;
            }
            cancelInternal(fresh, "用户取消了流水线");
        }
    }

    /** 重试失败的阶段 */
    public void retry(Long runId) {
        int failedIndex;
        synchronized (lockOf(runId)) {
            PipelineRun run = requireRun(runId);
            if (run.getStatus() != RunStatus.FAILED) {
                throw new IllegalStateException("只有失败的流水线可以重试（当前状态：" + run.getStatus() + "）");
            }
            List<StageExecution> stages = stageRepository.findByRunIdOrderByOrderIndexAsc(runId);
            StageExecution failed = stages.stream()
                    .filter(s -> s.getStatus() == StageStatus.FAILED)
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("找不到失败的阶段"));
            failed.setStatus(StageStatus.PENDING);
            failed.setErrorMessage(null);
            failed.setStartedAt(null);
            failed.setFinishedAt(null);
            stageRepository.save(failed);

            run.setStatus(RunStatus.PENDING);
            run.setErrorMessage(null);
            run.setFinishedAt(null);
            run.setCurrentStage(failed.getStageCode());
            run.setUpdatedAt(Instant.now());
            runRepository.save(run);
            runLogService.log(runId, failed.getStageCode(), LogLevel.INFO,
                    "↻ 重试阶段「" + failed.getStageCode().getLabel() + "」");
            failedIndex = failed.getOrderIndex();
        }
        schedule(runId, failedIndex);
    }

    // ------------------------------------------------------------------ 核心执行循环

    private void schedule(Long runId, int startIndex) {
        executor.execute(() -> {
            try {
                runFrom(runId, startIndex);
            } catch (Throwable t) {
                log.error("流水线执行异常 runId={}", runId, t);
                markFailedQuietly(runId, t);
            }
        });
    }

    /**
     * 从第 startIndex 个阶段开始顺序执行，直到完成 / 需要审批 / 失败 / 取消。
     */
    private void runFrom(Long runId, int startIndex) {
        synchronized (lockOf(runId)) {
            PipelineRun run = requireRun(runId);
            if (run.getStatus().isTerminal()) {
                return;
            }
            Project project = projectService.get(run.getProjectId());
            Path workspace = projectService.workspaceOf(project);
            List<StageExecution> stages = stageRepository.findByRunIdOrderByOrderIndexAsc(runId);

            run.setStatus(RunStatus.RUNNING);
            run.setErrorMessage(null);
            run.setFinishedAt(null);
            run.setUpdatedAt(Instant.now());
            runRepository.save(run);

            if (startIndex == 0) {
                runLogService.log(runId, null, LogLevel.INFO, "流水线启动：项目「" + project.getName() + "」，分支 "
                        + run.getBranch() + "，审批模式：" + run.getApprovalMode().getLabel());
            }

            for (int i = startIndex; i < stages.size(); i++) {
                if (cancelRequests.remove(runId)) {
                    cancelInternal(run, "用户取消了流水线");
                    return;
                }
                StageExecution stage = stages.get(i);
                StageCode code = stage.getStageCode();

                run.setCurrentStage(code);
                run.setUpdatedAt(Instant.now());
                runRepository.save(run);

                stage.setStatus(StageStatus.RUNNING);
                stage.setAttempt(stage.getAttempt() + 1);
                stage.setStartedAt(Instant.now());
                stage.setFinishedAt(null);
                stage.setErrorMessage(null);
                stageRepository.save(stage);

                runLogService.log(runId, code, LogLevel.INFO, "▶ [" + code.getLabel() + "] 开始执行（第 "
                        + stage.getAttempt() + " 次），角色：" + code.getRoleZh() + " / " + code.getRole());
                long t0 = System.currentTimeMillis();

                try {
                    Agent agent = agentRegistry.get(code);
                    LogSink sink = (level, msg) -> runLogService.log(runId, code, level, msg);
                    AgentContext ctx = new AgentContext(
                            runId, project.getId(), project.getName(), project.getTechStack(),
                            code, run.getRequirement(),
                            contextAssembler.assemble(runId, code),
                            stage.getFeedback(), workspace, stage.getAttempt(), sink);
                    AgentResult result = agent.execute(ctx);

                    // 1. 写文件 + 记录产物快照
                    List<WorkspaceFileService.WrittenFile> written = workspaceFileService.writeAll(workspace, result.files());
                    for (WorkspaceFileService.WrittenFile file : written) {
                        Artifact artifact = new Artifact();
                        artifact.setRunId(runId);
                        artifact.setStageId(stage.getId());
                        artifact.setStageCode(code);
                        artifact.setPath(file.path());
                        artifact.setContent(file.content());
                        artifact.setSize(file.size());
                        artifact.setAttempt(stage.getAttempt());
                        artifact.setCreatedAt(Instant.now());
                        artifactRepository.save(artifact);
                    }
                    runLogService.log(runId, code, LogLevel.INFO, "写入 " + written.size() + " 个文件："
                            + written.stream().map(WorkspaceFileService.WrittenFile::path)
                            .reduce((a, b) -> a + ", " + b).orElse(""));

                    // 2. git commit 到运行分支
                    String commitMessage = "[agentflow][" + code.name() + "] " + code.getLabel()
                            + " (run #" + runId + ", attempt " + stage.getAttempt() + ")";
                    CommitInfo commit = gitService.commitAll(workspace, commitMessage,
                            properties.getGit().getAuthorName(), properties.getGit().getAuthorEmail());
                    if (commit != null) {
                        stage.setCommitId(commit.shortId());
                        runLogService.log(runId, code, LogLevel.INFO,
                                "git commit " + commit.shortId() + " → 分支 " + run.getBranch());
                    }

                    // 3. 阶段成功
                    stage.setSummary(result.summary());
                    stage.setStatus(StageStatus.SUCCEEDED);
                    stage.setFeedback(null);
                    stage.setFinishedAt(Instant.now());
                    stageRepository.save(stage);
                    long seconds = Math.max(0, (System.currentTimeMillis() - t0) / 1000);
                    runLogService.log(runId, code, LogLevel.SUCCESS,
                            "✔ [" + code.getLabel() + "] 完成，耗时 " + seconds + "s");
                } catch (Exception e) {
                    log.error("阶段执行失败 runId={} stage={}", runId, code, e);
                    String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    stage.setStatus(StageStatus.FAILED);
                    stage.setErrorMessage("阶段「" + code.getLabel() + "」失败：" + truncate(msg, 2000));
                    stage.setFinishedAt(Instant.now());
                    stageRepository.save(stage);

                    run.setStatus(RunStatus.FAILED);
                    run.setErrorMessage("阶段「" + code.getLabel() + "」失败：" + truncate(msg, 2000));
                    run.setUpdatedAt(Instant.now());
                    runRepository.save(run);
                    runLogService.log(runId, code, LogLevel.ERROR,
                            "✘ [" + code.getLabel() + "] 失败：" + truncate(msg, 2000));
                    return;
                }

                if (cancelRequests.remove(runId)) {
                    cancelInternal(run, "用户取消了流水线");
                    return;
                }

                // 4. 审批门
                boolean isLast = (i == stages.size() - 1);
                if (!isLast && run.getApprovalMode().requiresApproval(code)) {
                    StageCode nextStage = stages.get(i + 1).getStageCode();
                    run.setStatus(RunStatus.WAITING_APPROVAL);
                    run.setCurrentStage(nextStage);
                    run.setUpdatedAt(Instant.now());
                    runRepository.save(run);
                    runLogService.log(runId, null, LogLevel.WARN,
                            "⏸ [" + code.getLabel() + "] 已完成，等待人工审批后进入「" + nextStage.getLabel() + "」阶段");
                    return;
                }
            }

            run.setStatus(RunStatus.COMPLETED);
            run.setFinishedAt(Instant.now());
            run.setUpdatedAt(Instant.now());
            runRepository.save(run);
            runLogService.log(runId, null, LogLevel.SUCCESS,
                    "🎉 流水线全部阶段完成！分支 " + run.getBranch() + " 已包含全部阶段的提交");
        }
    }

    // ------------------------------------------------------------------ 辅助

    private void cancelInternal(PipelineRun run, String reason) {
        run.setStatus(RunStatus.CANCELLED);
        run.setFinishedAt(Instant.now());
        run.setUpdatedAt(Instant.now());
        runRepository.save(run);
        runLogService.log(run.getId(), null, LogLevel.WARN, "⏹ " + reason);
    }

    private void markFailedQuietly(Long runId, Throwable t) {
        try {
            synchronized (lockOf(runId)) {
                PipelineRun run = runRepository.findById(runId).orElse(null);
                if (run == null || run.getStatus().isTerminal()) {
                    return;
                }
                String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                run.setStatus(RunStatus.FAILED);
                run.setErrorMessage("流水线执行异常：" + truncate(msg, 2000));
                run.setUpdatedAt(Instant.now());
                runRepository.save(run);
                runLogService.log(runId, null, LogLevel.ERROR, "✘ 流水线执行异常：" + truncate(msg, 2000));
            }
        } catch (Exception e) {
            log.error("标记运行失败状态时出错 runId={}", runId, e);
        }
    }

    private void saveApproval(Long runId, StageCode stage, StageCode nextStage, String decision, String comment) {
        ApprovalRecord record = new ApprovalRecord();
        record.setRunId(runId);
        record.setStageCode(stage);
        record.setNextStage(nextStage);
        record.setDecision(decision);
        record.setComment(comment == null ? "" : truncate(comment.trim(), 2000));
        record.setCreatedAt(Instant.now());
        approvalRepository.save(record);
    }

    private PipelineRun requireRun(Long runId) {
        return runRepository.findById(runId)
                .orElseThrow(() -> new NotFoundException("流水线运行不存在: " + runId));
    }

    private Object lockOf(Long runId) {
        return runLocks.computeIfAbsent(runId, k -> new Object());
    }

    private static int indexOf(List<StageExecution> stages, StageCode code) {
        if (code == null) {
            return -1;
        }
        for (int i = 0; i < stages.size(); i++) {
            if (stages.get(i).getStageCode() == code) {
                return i;
            }
        }
        return -1;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
