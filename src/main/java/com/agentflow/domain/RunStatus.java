package com.agentflow.domain;

/**
 * 流水线运行状态。
 */
public enum RunStatus {
    /** 已创建，等待调度执行 */
    PENDING,
    /** 正在执行某个阶段 */
    RUNNING,
    /** 阶段产物等待人工审批（通过后继续，打回则返工） */
    WAITING_APPROVAL,
    /** 六个阶段全部完成 */
    COMPLETED,
    /** 某阶段执行失败，可重试 */
    FAILED,
    /** 已取消 */
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
