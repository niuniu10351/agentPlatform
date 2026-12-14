package com.agentflow.domain;

/**
 * 人工审批策略：控制哪些阶段完成后需要人工确认才能进入下一阶段。
 */
public enum ApprovalMode {

    /** 全自动，不设审批门 */
    NONE("全自动"),
    /** 关键节点审批：架构设计后、编码实现后、测试验证后（进入部署前） */
    KEY_GATES("关键节点审批"),
    /** 每个阶段完成后都需审批 */
    EVERY_STAGE("每阶段审批");

    private final String label;

    ApprovalMode(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /**
     * 判断某个已完成阶段之后是否需要人工审批。
     */
    public boolean requiresApproval(StageCode completedStage) {
        if (completedStage == null || completedStage.next() == null) {
            return false; // 最后一个阶段之后没有下一步
        }
        return switch (this) {
            case NONE -> false;
            case EVERY_STAGE -> true;
            case KEY_GATES -> completedStage == StageCode.ARCHITECTURE_DESIGN
                    || completedStage == StageCode.IMPLEMENTATION
                    || completedStage == StageCode.TESTING;
        };
    }
}
