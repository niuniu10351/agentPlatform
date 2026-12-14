package com.agentflow.llm;

import com.agentflow.config.LlmProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;
import java.util.Set;

/**
 * 根据 agentflow.llm.provider 装配对应的 ChatModel 实现，实现大模型的可插拔切换。
 */
@Configuration
public class LlmConfig {

    private static final Logger log = LoggerFactory.getLogger(LlmConfig.class);

    private static final Set<String> OPENAI_COMPATIBLE = Set.of(
            "openai", "openai-compatible", "deepseek", "qwen", "zhipu", "kimi", "moonshot");

    @Bean
    public ChatModel chatModel(LlmProperties props) {
        String provider = props.getProvider() == null || props.getProvider().isBlank()
                ? "mock" : props.getProvider().trim().toLowerCase(Locale.ROOT);

        LlmPreset preset = LlmPreset.find(provider).orElse(null);
        if (preset != null) {
            if (props.getBaseUrl() == null || props.getBaseUrl().isBlank()) {
                props.setBaseUrl(preset.getBaseUrl());
            }
            if (props.getModel() == null || props.getModel().isBlank()) {
                props.setModel(preset.getModel());
            }
        }

        ChatModel model;
        if ("mock".equals(provider)) {
            model = new MockChatModel();
        } else if ("ollama".equals(provider)) {
            model = new OllamaChatModel(props);
        } else if ("anthropic".equals(provider) || "claude".equals(provider)) {
            model = new AnthropicChatModel(props);
        } else if (OPENAI_COMPATIBLE.contains(provider)) {
            if (props.getBaseUrl() == null || props.getBaseUrl().isBlank()) {
                throw new IllegalStateException("provider=" + provider + " 需要配置 agentflow.llm.base-url");
            }
            model = new OpenAiCompatibleChatModel(props);
        } else {
            throw new IllegalStateException("不支持的 LLM provider: " + provider
                    + "（支持 mock / openai / deepseek / qwen / zhipu / kimi / ollama / anthropic）");
        }
        log.info("LLM 已装配: provider={} model={} baseUrl={}", model.provider(), model.modelName(),
                props.getBaseUrl() == null || props.getBaseUrl().isBlank() ? "(none)" : props.getBaseUrl());
        return model;
    }
}
