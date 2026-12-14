package com.agentflow.web;

import com.agentflow.config.AgentFlowProperties;
import com.agentflow.config.LlmProperties;
import com.agentflow.domain.ApprovalMode;
import com.agentflow.domain.StageCode;
import com.agentflow.llm.ChatModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

/**
 * 平台元信息：当前 LLM 装配、阶段列表、审批模式、工作区根目录。
 */
@RestController
@RequestMapping("/api/meta")
public class MetaController {

    private final ChatModel chatModel;
    private final LlmProperties llmProperties;
    private final AgentFlowProperties properties;

    public MetaController(ChatModel chatModel, LlmProperties llmProperties, AgentFlowProperties properties) {
        this.chatModel = chatModel;
        this.llmProperties = llmProperties;
        this.properties = properties;
    }

    @GetMapping
    public Dtos.MetaDto meta() {
        boolean mock = "mock".equalsIgnoreCase(chatModel.provider());
        boolean needKey = !mock && !"ollama".equalsIgnoreCase(chatModel.provider());
        boolean apiKeyConfigured = !needKey || (llmProperties.getApiKey() != null && !llmProperties.getApiKey().isBlank());
        Dtos.LlmInfo llm = new Dtos.LlmInfo(
                chatModel.provider(),
                chatModel.modelName(),
                llmProperties.getBaseUrl() == null ? "" : llmProperties.getBaseUrl(),
                apiKeyConfigured,
                mock);
        List<Dtos.StageInfo> stages = Arrays.stream(StageCode.values())
                .map(s -> new Dtos.StageInfo(s.name(), s.getLabel(), s.getRole(), s.getRoleZh()))
                .toList();
        List<Dtos.ApprovalModeInfo> modes = Arrays.stream(ApprovalMode.values())
                .map(m -> new Dtos.ApprovalModeInfo(m.name(), m.getLabel()))
                .toList();
        return new Dtos.MetaDto("AgentFlow", "0.1.0", llm, stages, modes, properties.workspacePath().toString());
    }
}
