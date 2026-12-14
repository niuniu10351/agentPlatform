package com.agentflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 一次流水线运行：针对一条需求，顺序驱动六个阶段 Agent 完成研发全流程。
 */
@Entity
@Table(name = "af_pipeline_run")
public class PipelineRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long projectId;

    @Column(length = 300)
    private String title;

    @Column(length = 200000)
    private String requirement;

    @Enumerated(EnumType.STRING)
    @Column(length = 30, nullable = false)
    private ApprovalMode approvalMode = ApprovalMode.KEY_GATES;

    /** 本次运行独占的 git 分支，例如 agentflow/run-1 */
    @Column(length = 200)
    private String branch;

    @Enumerated(EnumType.STRING)
    @Column(length = 30, nullable = false)
    private RunStatus status = RunStatus.PENDING;

    /** 正在执行的阶段；WAITING_APPROVAL 时表示审批通过后将要进入的阶段 */
    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private StageCode currentStage;

    @Column(length = 4000)
    private String errorMessage;

    private Instant createdAt;
    private Instant updatedAt;
    private Instant finishedAt;

    @PrePersist
    public void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getProjectId() {
        return projectId;
    }

    public void setProjectId(Long projectId) {
        this.projectId = projectId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getRequirement() {
        return requirement;
    }

    public void setRequirement(String requirement) {
        this.requirement = requirement;
    }

    public ApprovalMode getApprovalMode() {
        return approvalMode;
    }

    public void setApprovalMode(ApprovalMode approvalMode) {
        this.approvalMode = approvalMode;
    }

    public String getBranch() {
        return branch;
    }

    public void setBranch(String branch) {
        this.branch = branch;
    }

    public RunStatus getStatus() {
        return status;
    }

    public void setStatus(RunStatus status) {
        this.status = status;
    }

    public StageCode getCurrentStage() {
        return currentStage;
    }

    public void setCurrentStage(StageCode currentStage) {
        this.currentStage = currentStage;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
