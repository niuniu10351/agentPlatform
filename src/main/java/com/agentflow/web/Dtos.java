package com.agentflow.web;

import java.time.Instant;
import java.util.List;

/**
 * Web 层请求/响应 DTO 集合（Java record）。
 */
public final class Dtos {

    private Dtos() {
    }

    // ------------------------------------------------------------------ meta

    public record StageInfo(String code, String label, String role, String roleZh) {
    }

    public record ApprovalModeInfo(String code, String label) {
    }

    public record LlmInfo(String provider, String model, String baseUrl, boolean apiKeyConfigured, boolean mock) {
    }

    public record MetaDto(String appName, String version, LlmInfo llm, List<StageInfo> stages,
                          List<ApprovalModeInfo> approvalModes, String workspaceRoot) {
    }

    /** 技术栈下拉选项：source = builtin（内置精选）/ github（在线查询到的热门框架） */
    public record TechStackOptionDto(String name, String category, String description, String language,
                                     Integer stars, String source) {
    }

    public record TechStackOptionsDto(List<TechStackOptionDto> items, boolean remoteUsed, Instant fetchedAt) {
    }

    // ------------------------------------------------------------------ project

    public record CreateProjectRequest(String name, String description, String techStack,
                                       String remoteUrl, String remoteToken, String ciType, String ciConfig) {
    }

    public record UpdateProjectRequest(String remoteUrl, String remoteToken, String ciType, String ciConfig) {
    }

    public record ProjectDto(Long id, String name, String description, String techStack, String repoPath,
                             String remoteUrl, boolean hasRemoteToken, String defaultBranch,
                             String ciType, String ciConfig, Instant createdAt, Instant updatedAt) {
    }

    // ------------------------------------------------------------------ run

    public record CreateRunRequest(String title, String requirement, String approvalMode) {
    }

    public record ApproveRequest(String comment) {
    }

    public record RejectRequest(String feedback) {
    }

    public record StageDto(Long id, String stageCode, String label, String role, String roleZh, String status,
                           int attempt, String summary, String commitId, String feedback, String errorMessage,
                           Instant startedAt, Instant finishedAt, int orderIndex) {
    }

    public record StageBriefDto(String stageCode, String label, String status) {
    }

    public record ApprovalDto(Long id, String stageCode, String stageLabel, String nextStage,
                              String nextStageLabel, String decision, String comment, Instant createdAt) {
    }

    public record ArtifactDto(Long id, String stageCode, String stageLabel, String path, int size,
                              int attempt, Instant createdAt) {
    }

    public record ArtifactContentDto(Long id, String stageCode, String path, String content, int attempt) {
    }

    public record PendingApprovalDto(String stageCode, String stageLabel, String nextStage, String nextStageLabel,
                                     String summary, int attempt) {
    }

    public record CiBuildDto(Long id, Long runId, String trigger, String command, String status,
                             Integer exitCode, String output, Instant startedAt, Instant finishedAt) {
    }

    public record RunDetailDto(Long id, Long projectId, String projectName, String title, String requirement,
                               String approvalMode, String approvalModeLabel, String branch, String status,
                               String currentStage, String currentStageLabel, String errorMessage,
                               Instant createdAt, Instant updatedAt, Instant finishedAt,
                               List<StageDto> stages, List<ApprovalDto> approvals, List<ArtifactDto> artifacts,
                               PendingApprovalDto pendingApproval, CiBuildDto latestCiBuild) {
    }

    public record RunSummaryDto(Long id, Long projectId, String title, String status, String approvalMode,
                                String branch, String currentStage, String currentStageLabel, String errorMessage,
                                Instant createdAt, Instant updatedAt, Instant finishedAt,
                                List<StageBriefDto> stages) {
    }

    public record LogDto(Long id, String stageCode, String stageLabel, String level, String message, Instant createdAt) {
    }

    public record CommitDto(String id, String shortId, String message, String author, long timestamp) {
    }

    public record WorkspaceFileDto(String path, long size) {
    }

    public record FileContentDto(String path, String content) {
    }

    public record ActionResponse(String message) {
    }
}
