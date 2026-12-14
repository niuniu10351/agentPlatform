package com.agentflow.llm;

import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 模拟模型：不调用任何外部服务，按阶段返回内置的示例产出（resources/mock/*.txt）。
 *
 * <p>用于无 API Key 时演示/测试完整流水线（写文件 → git 提交 → 审批 → 构建 → 部署产物）。
 * 接入真实大模型只需把 agentflow.llm.provider 改为对应提供方。</p>
 */
public class MockChatModel implements ChatModel {

    @Override
    public String provider() {
        return "mock";
    }

    @Override
    public String modelName() {
        return "mock-model";
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        String stage = request.metadata("stage");
        String resource = "mock/" + (stage == null ? "default" : stage.toLowerCase().replace('_', '-')) + ".txt";
        String content = load(resource);
        if (content == null) {
            content = load("mock/default.txt");
        }
        if (content == null) {
            content = "=== FILE: docs/output.md ===\n# 模拟输出\n\n未找到 mock 模板 " + resource + "。\n=== END FILE ===\n";
        }
        return new ChatResponse(content, "mock-model", 0, 0, "stop");
    }

    private String load(String resource) {
        ClassPathResource res = new ClassPathResource(resource);
        if (!res.exists()) {
            return null;
        }
        try (InputStream in = res.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}
