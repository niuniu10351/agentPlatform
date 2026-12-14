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
}
