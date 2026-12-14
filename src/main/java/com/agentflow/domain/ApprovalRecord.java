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
 * 人工审批记录：通过（APPROVED）或打回（REJECTED）。
 */
@Entity
@Table(name = "af_approval_record", indexes = {
        @Index(name = "idx_approval_run", columnList = "runId")
})
public class ApprovalRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long runId;

    /** 被审批的阶段（已完成） */
    @Enumerated(EnumType.STRING)
    @Column(length = 40, nullable = false)
    private StageCode stageCode;

    /** 审批通过后进入的阶段 */
    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private StageCode nextStage;

    /** APPROVED / REJECTED */
    @Column(length = 20, nullable = false)
    private String decision;

    @Column(length = 4000)
    private String comment;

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

    public StageCode getNextStage() {
        return nextStage;
    }

    public void setNextStage(StageCode nextStage) {
        this.nextStage = nextStage;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
