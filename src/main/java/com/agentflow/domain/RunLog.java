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
 * 流水线运行日志（按 runId + 自增 id 增量拉取）。
 */
@Entity
@Table(name = "af_run_log", indexes = {
        @Index(name = "idx_log_run", columnList = "runId")
})
public class RunLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long runId;

    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private StageCode stageCode;

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private LogLevel level = LogLevel.INFO;

    @Column(length = 8000)
    private String message;

    private Instant createdAt;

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

    public StageCode getStageCode() {
        return stageCode;
    }

    public void setStageCode(StageCode stageCode) {
        this.stageCode = stageCode;
    }

    public LogLevel getLevel() {
        return level;
    }

    public void setLevel(LogLevel level) {
        this.level = level;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
