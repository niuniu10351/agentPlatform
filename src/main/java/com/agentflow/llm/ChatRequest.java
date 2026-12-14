package com.agentflow.llm;

import java.util.List;
import java.util.Map;

/**
 * 一次模型调用请求。model / temperature / maxTokens 为 null 时使用配置默认值。
 * metadata 用于携带平台上下文（例如 stage=IMPLEMENTATION），不发送给模型。
 */
public record ChatRequest(
        String model,
        List<ChatMessage> messages,
        Double temperature,
        Integer maxTokens,
        Map<String, String> metadata) {

    public ChatRequest {
        metadata = metadata == null ? Map.of() : metadata;
    }

    public static ChatRequest of(List<ChatMessage> messages, Map<String, String> metadata) {
        return new ChatRequest(null, messages, null, null, metadata);
    }

    public String metadata(String key) {
        return metadata.get(key);
    }
}
