package com.agentflow.domain;

/**
 * 研发流水线的六个阶段（顺序即执行顺序）。
 */
public enum StageCode {

    REQUIREMENT_ANALYSIS("需求分析", "Requirement Analyst", "需求分析师"),
    ARCHITECTURE_DESIGN("架构设计", "System Architect", "系统架构师"),
    DETAILED_DESIGN("详细设计", "Technical Designer", "详细设计工程师"),
    IMPLEMENTATION("编码实现", "Software Engineer", "后端开发工程师"),
    TESTING("测试验证", "QA Engineer", "测试工程师"),
    DEPLOYMENT("部署上线", "DevOps Engineer", "DevOps 工程师");

    private final String label;
    private final String role;
    private final String roleZh;

    StageCode(String label, String role, String roleZh) {
        this.label = label;
        this.role = role;
        this.roleZh = roleZh;
    }

    public String getLabel() {
        return label;
    }

    public String getRole() {
        return role;
    }

    public String getRoleZh() {
        return roleZh;
    }

    public int order() {
        return ordinal();
    }

    /** 下一个阶段，最后一个阶段返回 null */
    public StageCode next() {
        StageCode[] values = values();
        int next = ordinal() + 1;
        return next < values.length ? values[next] : null;
    }

    public static StageCode fromString(String value) {
        if (value == null) {
            return null;
        }
        return StageCode.valueOf(value.trim().toUpperCase());
    }
}
