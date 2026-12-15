package com.agentflow.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 平台级配置（agentflow.*）。
 */
@ConfigurationProperties(prefix = "agentflow")
public class AgentFlowProperties {

    /** 被管理的 git 仓库工作区的根目录 */
    private String workspaceRoot = "./data/workspaces";

    private GitProps git = new GitProps();
    private CiProps ci = new CiProps();
    private CatalogProps catalog = new CatalogProps();

    public Path workspacePath() {
        return Paths.get(workspaceRoot).toAbsolutePath().normalize();
    }

    public String getWorkspaceRoot() {
        return workspaceRoot;
    }

    public void setWorkspaceRoot(String workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    public GitProps getGit() {
        return git;
    }

    public void setGit(GitProps git) {
        this.git = git;
    }

    public CiProps getCi() {
        return ci;
    }

    public void setCi(CiProps ci) {
        this.ci = ci;
    }

    public CatalogProps getCatalog() {
        return catalog;
    }

    public void setCatalog(CatalogProps catalog) {
        this.catalog = catalog;
    }

    public static class GitProps {
        private String authorName = "AgentFlow";
        private String authorEmail = "agentflow@local";

        public String getAuthorName() {
            return authorName;
        }

        public void setAuthorName(String authorName) {
            this.authorName = authorName;
        }

        public String getAuthorEmail() {
            return authorEmail;
        }

        public void setAuthorEmail(String authorEmail) {
            this.authorEmail = authorEmail;
        }
    }

    public static class CiProps {
        private boolean enabled = true;
        private String mvnCommand = "mvn";
        private String javaHome = "";
        private int timeoutSeconds = 300;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getMvnCommand() {
            return mvnCommand;
        }

        public void setMvnCommand(String mvnCommand) {
            this.mvnCommand = mvnCommand;
        }

        public String getJavaHome() {
            return javaHome;
        }

        public void setJavaHome(String javaHome) {
            this.javaHome = javaHome;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }
    }

    /** 技术栈下拉目录（在线查询主流开发框架）配置 */
    public static class CatalogProps {
        /** 打开技术栈下拉时是否联网查询当前主流开发框架（GitHub 搜索 API）；关闭或失败时使用内置精选列表 */
        private boolean remoteEnabled = true;
        /** 在线查询结果缓存时间（分钟） */
        private int cacheMinutes = 240;
        /** 在线查询失败后的重试间隔（分钟） */
        private int retryMinutes = 2;
        /** 在线查询超时时间（秒） */
        private int timeoutSeconds = 8;
        /** 在线数据源：GitHub 仓库搜索 API（按 star 热度返回框架类仓库） */
        private String remoteUrl = "https://api.github.com/search/repositories?q=topic:framework&sort=stars&order=desc&per_page=30";

        public boolean isRemoteEnabled() {
            return remoteEnabled;
        }

        public void setRemoteEnabled(boolean remoteEnabled) {
            this.remoteEnabled = remoteEnabled;
        }

        public int getCacheMinutes() {
            return cacheMinutes;
        }

        public void setCacheMinutes(int cacheMinutes) {
            this.cacheMinutes = cacheMinutes;
        }

        public int getRetryMinutes() {
            return retryMinutes;
        }

        public void setRetryMinutes(int retryMinutes) {
            this.retryMinutes = retryMinutes;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        public String getRemoteUrl() {
            return remoteUrl;
        }

        public void setRemoteUrl(String remoteUrl) {
            this.remoteUrl = remoteUrl;
        }
    }
}
