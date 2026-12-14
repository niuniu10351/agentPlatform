package com.agentflow.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 大模型接入配置（agentflow.llm.*）。
 */
@ConfigurationProperties(prefix = "agentflow.llm")
public class LlmProperties {

    /** mock | openai | deepseek | qwen | zhipu | kimi | ollama | anthropic */
    private String provider = "mock";
    private String baseUrl = "";
    private String apiKey = "";
    private String model = "";
    private double temperature = 0.2;
    private int maxTokens = 8192;
    private int timeoutSeconds = 180;
    private String anthropicVersion = "2023-06-01";

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public double getTemperature() {
        return temperature;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public String getAnthropicVersion() {
        return anthropicVersion;
    }

    public void setAnthropicVersion(String anthropicVersion) {
        this.anthropicVersion = anthropicVersion;
    }
}
