package com.agentflow.web;

import com.agentflow.config.AgentFlowProperties;
import com.agentflow.config.LlmProperties;
import com.agentflow.domain.ApprovalMode;
import com.agentflow.domain.StageCode;
import com.agentflow.llm.ChatModel;
import com.agentflow.service.TechStackCatalogService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

/**
 * 平台元信息：当前 LLM 装配、阶段列表、审批模式、工作区根目录、技术栈下拉选项。
 */
@RestController
@RequestMapping("/api/meta")
public class MetaController {

    private final ChatModel chatModel;
    private final LlmProperties llmProperties;
    private final AgentFlowProperties properties;
    private final TechStackCatalogService techStackCatalogService;

    public MetaController(ChatModel chatModel, LlmProperties llmProperties, AgentFlowProperties properties,
                          TechStackCatalogService techStackCatalogService) {
        this.chatModel = chatModel;
        this.llmProperties = llmProperties;
        this.properties = properties;
        this.techStackCatalogService = techStackCatalogService;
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

    /**
     * 技术栈下拉选项：内置精选列表 + 联网查询到的当前热门框架（GitHub 搜索 API，带缓存，失败自动回退内置列表）。
     * 供新建项目弹窗的「技术栈约束」多选下拉使用。
     */
    @GetMapping("/tech-stack-options")
    public Dtos.TechStackOptionsDto techStackOptions(@RequestParam(required = false) String q) {
        TechStackCatalogService.Catalog catalog = techStackCatalogService.catalog(q);
        List<Dtos.TechStackOptionDto> items = catalog.items().stream()
                .map(o -> new Dtos.TechStackOptionDto(o.name(), o.category(), o.description(),
                        o.language(), o.stars(), o.source()))
                .toList();
        return new Dtos.TechStackOptionsDto(items, catalog.remoteUsed(), catalog.fetchedAt());
    }
}
