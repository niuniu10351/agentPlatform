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

    /** 仅 Ollama：是否开启思考（true/false；null 表示不传给 Ollama，使用模型默认）。qwen3.5 等思考型模型建议 false */
    private Boolean think;

    /** 仅 Ollama：上下文窗口大小（num_ctx，token）；null 表示不传，使用 Ollama 默认（通常 4096） */
    private Integer numCtx;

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

    public Boolean getThink() {
        return think;
    }

    public void setThink(Boolean think) {
        this.think = think;
    }

    public Integer getNumCtx() {
        return numCtx;
    }

    public void setNumCtx(Integer numCtx) {
        this.numCtx = numCtx;
    }
}
