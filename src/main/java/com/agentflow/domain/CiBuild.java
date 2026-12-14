package com.agentflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * CI 构建记录：本地构建（mvn test）或远程 CI 触发（GitHub Actions / GitLab CI / Jenkins）。
 */
@Entity
@Table(name = "af_ci_build", indexes = {
        @Index(name = "idx_ci_run", columnList = "runId")
})
public class CiBuild {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long runId;

    @Column(nullable = false)
    private Long projectId;

    /** LOCAL / GITHUB_ACTIONS / GITLAB_CI / JENKINS */
    @Column(length = 30, nullable = false)
    private String trigger;

    @Column(length = 1000)
    private String command;

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private CiBuildStatus status = CiBuildStatus.RUNNING;

    private Integer exitCode;

    @Column(length = 500000)
    private String output;

    private Instant startedAt;
    private Instant finishedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getRunId() {
        return runId;
    }

    public void setRunId(Long runId) {
        this.runId = runId;
    }

    public Long getProjectId() {
        return projectId;
    }

    public void setProjectId(Long projectId) {
        this.projectId = projectId;
    }

    public String getTrigger() {
        return trigger;
    }

    public void setTrigger(String trigger) {
        this.trigger = trigger;
    }

    public String getCommand() {
        return command;
    }

    public void setCommand(String command) {
        this.command = command;
    }

    public CiBuildStatus getStatus() {
        return status;
    }

    public void setStatus(CiBuildStatus status) {
        this.status = status;
    }

    public Integer getExitCode() {
        return exitCode;
    }

    public void setExitCode(Integer exitCode) {
        this.exitCode = exitCode;
    }

    public String getOutput() {
        return output;
    }

    public void setOutput(String output) {
        this.output = output;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
