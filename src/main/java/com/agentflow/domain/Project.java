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
 * 研发项目：对应一个被平台管理的 git 仓库（工作区 + 可选远程仓库 + CI 配置）。
 */
@Entity
@Table(name = "af_project")
public class Project {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 120)
    private String name;

    @Column(length = 2000)
    private String description;

    @Column(length = 500)
    private String techStack;

    /** 相对于 agentflow.workspace-root 的仓库路径，例如 projects/p1 */
    @Column(length = 500)
    private String repoPath;

    @Column(length = 1000)
    private String remoteUrl;

    @Column(length = 500)
    private String remoteToken;

    @Column(length = 100)
    private String defaultBranch = "main";

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private CiType ciType = CiType.NONE;

    /** JSON 配置：GITHUB_ACTIONS:{owner,repo,workflow,ref,token} GITLAB_CI:{projectId,baseUrl,ref,token} JENKINS:{jobUrl,token} */
    @Column(length = 4000)
    private String ciConfig;

    private Instant createdAt;
    private Instant updatedAt;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getTechStack() {
        return techStack;
    }

    public void setTechStack(String techStack) {
        this.techStack = techStack;
    }

    public String getRepoPath() {
        return repoPath;
    }

    public void setRepoPath(String repoPath) {
        this.repoPath = repoPath;
    }

    public String getRemoteUrl() {
        return remoteUrl;
    }

    public void setRemoteUrl(String remoteUrl) {
        this.remoteUrl = remoteUrl;
    }

    public String getRemoteToken() {
        return remoteToken;
    }

    public void setRemoteToken(String remoteToken) {
        this.remoteToken = remoteToken;
    }

    public String getDefaultBranch() {
        return defaultBranch;
    }

    public void setDefaultBranch(String defaultBranch) {
        this.defaultBranch = defaultBranch;
    }

    public CiType getCiType() {
        return ciType;
    }

    public void setCiType(CiType ciType) {
        this.ciType = ciType;
    }

    public String getCiConfig() {
        return ciConfig;
    }

    public void setCiConfig(String ciConfig) {
        this.ciConfig = ciConfig;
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
}
