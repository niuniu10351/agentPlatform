package com.agentflow.agent;

import com.agentflow.config.LlmProperties;
import com.agentflow.domain.StageCode;
import com.agentflow.llm.ChatModel;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/**
 * 阶段 Agent 注册表：把六个阶段与各自 Prompt、默认产出文档绑定起来。
 * 新增/替换某个阶段的 Agent 只需修改这里（或替换对应 Prompt 文件）。
 */
@Component
public class AgentRegistry {

    private final Map<StageCode, Agent> agents = new EnumMap<>(StageCode.class);

    public AgentRegistry(ChatModel chatModel, LlmProperties llmProperties) {
        register(new StageAgent(chatModel, llmProperties, StageCode.REQUIREMENT_ANALYSIS,
                "prompts/requirement-analysis.md", "docs/01-requirements.md"));
        register(new StageAgent(chatModel, llmProperties, StageCode.ARCHITECTURE_DESIGN,
                "prompts/architecture-design.md", "docs/02-architecture.md"));
        register(new StageAgent(chatModel, llmProperties, StageCode.DETAILED_DESIGN,
                "prompts/detailed-design.md", "docs/03-detailed-design.md"));
        register(new StageAgent(chatModel, llmProperties, StageCode.IMPLEMENTATION,
                "prompts/implementation.md", "docs/04-implementation-notes.md"));
        register(new StageAgent(chatModel, llmProperties, StageCode.TESTING,
                "prompts/testing.md", "docs/05-test-report.md"));
        register(new StageAgent(chatModel, llmProperties, StageCode.DEPLOYMENT,
                "prompts/deployment.md", "docs/06-deployment.md"));
    }

    private void register(Agent agent) {
        agents.put(agent.stage(), agent);
    }

    public Agent get(StageCode stage) {
        Agent agent = agents.get(stage);
        if (agent == null) {
            throw new IllegalStateException("未注册阶段 Agent: " + stage);
        }
        return agent;
    }

    public Collection<Agent> all() {
        return agents.values();
    }
}
