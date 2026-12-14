package com.agentflow.domain;

/**
 * 项目关联的远程 CI 系统类型。
 */
public enum CiType {
    NONE,
    GITHUB_ACTIONS,
    GITLAB_CI,
    JENKINS
}
