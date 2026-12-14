package com.agentflow.llm;

/**
 * 统一的大模型调用抽象。平台所有 Agent 只依赖此接口，具体提供方由配置决定。
 */
public interface ChatModel {

    /** 提供方标识，例如 mock / openai / ollama / anthropic */
    String provider();

    /** 实际使用的模型名 */
    String modelName();

    ChatResponse chat(ChatRequest request);
}
