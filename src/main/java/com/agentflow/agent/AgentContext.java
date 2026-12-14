package com.agentflow.agent;

import com.agentflow.domain.StageCode;

import java.nio.file.Path;
import java.util.Map;

/**
 * Agent 执行上下文：一次阶段执行的完整输入。
 */
public record AgentContext(
        long runId,
        long projectId,
        String projectName,
        String techStack,
        StageCode stage,
        String requirement,
        /** 上游阶段产出文本，key 为阶段（按阶段顺序排列） */
        Map<StageCode, String> priorOutputs,
        /** 审批打回后的返工意见（首次执行时为 null） */
        String feedback,
        Path workspace,
        int attempt,
        LogSink log) {
}
