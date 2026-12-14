package com.agentflow.llm;

import java.util.Locale;
import java.util.Optional;

/**
 * 常见大模型提供方的预设（默认 base-url 与模型名），未显式配置时使用。
 */
public enum LlmPreset {

    OPENAI("openai", "https://api.openai.com/v1", "gpt-4o-mini"),
    DEEPSEEK("deepseek", "https://api.deepseek.com/v1", "deepseek-chat"),
    QWEN("qwen", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    ZHIPU("zhipu", "https://open.bigmodel.cn/api/paas/v4", "glm-4-plus"),
    KIMI("kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k"),
    OLLAMA("ollama", "http://localhost:11434", "qwen2.5-coder:7b"),
    ANTHROPIC("anthropic", "https://api.anthropic.com", "claude-sonnet-4-5");

    private final String code;
    private final String baseUrl;
    private final String model;

    LlmPreset(String code, String baseUrl, String model) {
        this.code = code;
        this.baseUrl = baseUrl;
        this.model = model;
    }

    public String getCode() {
        return code;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getModel() {
        return model;
    }

    public static Optional<LlmPreset> find(String provider) {
        if (provider == null) {
            return Optional.empty();
        }
        String normalized = provider.trim().toLowerCase(Locale.ROOT);
        if ("openai-compatible".equals(normalized)) {
            return Optional.of(OPENAI);
        }
        if ("claude".equals(normalized)) {
            return Optional.of(ANTHROPIC);
        }
        if ("moonshot".equals(normalized)) {
            return Optional.of(KIMI);
        }
        for (LlmPreset preset : values()) {
            if (preset.code.equals(normalized)) {
                return Optional.of(preset);
            }
        }
        return Optional.empty();
    }
}
