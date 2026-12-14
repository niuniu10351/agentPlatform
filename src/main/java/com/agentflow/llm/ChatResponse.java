package com.agentflow.llm;

/**
 * 模型调用结果。
 */
public record ChatResponse(
        String content,
        String model,
        int promptTokens,
        int completionTokens,
        String finishReason) {

    public static ChatResponse of(String content, String model) {
        return new ChatResponse(content, model, 0, 0, "stop");
    }
}
