package com.agentflow.agent;

import com.agentflow.domain.StageCode;

/**
 * 阶段 Agent：每个研发阶段对应一个 Agent 角色，负责把输入转化为写入仓库的产出文件。
 */
public interface Agent {

    StageCode stage();

    AgentResult execute(AgentContext context);
}
