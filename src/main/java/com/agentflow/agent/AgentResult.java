package com.agentflow.agent;

import java.util.Map;

/**
 * Agent 执行结果：待写入仓库的文件集合（相对路径 -> 内容）+ 阶段总结 + 原始模型输出。
 */
public record AgentResult(
        Map<String, String> files,
        String summary,
        String rawOutput,
        String model,
        int promptTokens,
        int completionTokens) {
}
