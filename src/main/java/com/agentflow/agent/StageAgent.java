package com.agentflow.agent;

import com.agentflow.config.LlmProperties;
import com.agentflow.domain.LogLevel;
import com.agentflow.domain.StageCode;
import com.agentflow.llm.ChatMessage;
import com.agentflow.llm.ChatModel;
import com.agentflow.llm.ChatRequest;
import com.agentflow.llm.ChatResponse;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 通用的阶段 Agent 实现：角色 Prompt（resources/prompts/*.md）+ 上游上下文 → 调用 ChatModel
 * → 解析文件块协议 → 返回待写入文件列表。
 */
public class StageAgent implements Agent {

    private static final String OUTPUT_PROTOCOL = """
            ===== 输出文件协议（必须严格遵守）=====
            你的回复只能包含一个或多个文件块，每个文件块格式如下（标记行必须独占一行）：
            === FILE: 相对路径 ===
            <该文件的完整内容>
            === END FILE ===

            规则：
            1. 路径必须是相对于仓库根目录的相对路径（例如 docs/01-requirements.md、src/main/java/com/example/Foo.java），禁止绝对路径，禁止包含 ..
            2. 每个文件块必须给出完整内容，禁止使用 “...”、“省略”、“同上” 等占位写法。
            3. 所有文件块之后，可选地附加一个总结块：
            === SUMMARY ===
            <不超过 200 字的阶段总结：产出了什么、关键决策、遗留风险>
            """;

    private final ChatModel chatModel;
    private final LlmProperties llmProperties;
    private final StageCode stage;
    private final String promptResource;
    private final String defaultDocPath;

    public StageAgent(ChatModel chatModel, LlmProperties llmProperties,
                      StageCode stage, String promptResource, String defaultDocPath) {
        this.chatModel = chatModel;
        this.llmProperties = llmProperties;
        this.stage = stage;
        this.promptResource = promptResource;
        this.defaultDocPath = defaultDocPath;
    }

    @Override
    public StageCode stage() {
        return stage;
    }

    @Override
    public AgentResult execute(AgentContext ctx) {
        String systemPrompt = loadResource(promptResource) + "\n\n" + OUTPUT_PROTOCOL;
        String userPrompt = buildUserPrompt(ctx);

        ctx.log().accept(LogLevel.INFO, "调用模型 " + chatModel.provider() + " / " + chatModel.modelName()
                + " 生成「" + stage.getLabel() + "」产物...");
        long start = System.currentTimeMillis();
        ChatResponse response = chatModel.chat(new ChatRequest(
                null,
                List.of(ChatMessage.system(systemPrompt), ChatMessage.user(userPrompt)),
                null,
                null,
                Map.of("stage", stage.name(), "runId", String.valueOf(ctx.runId()))));
        long elapsedMs = System.currentTimeMillis() - start;

        String raw = response.content() == null ? "" : response.content();
        ctx.log().accept(LogLevel.INFO, "模型返回 " + raw.length() + " 字符，耗时 " + elapsedMs + " ms"
                + "（tokens: " + response.promptTokens() + " + " + response.completionTokens() + "）");

        FileBlockParser.ParseResult parsed = FileBlockParser.parse(raw);
        Map<String, String> files = new LinkedHashMap<>(parsed.files());
        if (files.isEmpty()) {
            ctx.log().accept(LogLevel.WARN, "模型输出中未检测到 FILE 块，按默认文档路径 " + defaultDocPath + " 保存原始输出");
            files.put(defaultDocPath, raw);
        }
        String summary = parsed.summary();
        if (summary == null || summary.isBlank()) {
            summary = fallbackSummary(raw);
        }
        if (summary.length() > 6000) {
            summary = summary.substring(0, 6000) + "...";
        }
        return new AgentResult(files, summary, raw, response.model(), response.promptTokens(), response.completionTokens());
    }

    private String buildUserPrompt(AgentContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 项目信息\n");
        sb.append("- 项目名称：").append(nullSafe(ctx.projectName())).append('\n');
        if (ctx.techStack() == null || ctx.techStack().isBlank()) {
            sb.append("- 技术栈约束：未指定（由后续架构设计阶段根据需求自主选型）\n\n");
        } else {
            sb.append("- 技术栈约束（必须遵守）：").append(ctx.techStack().trim()).append("\n\n");
        }

        sb.append("# 原始需求\n").append(nullSafe(ctx.requirement())).append("\n\n");

        sb.append("# 上游阶段产出\n");
        Map<StageCode, String> prior = ctx.priorOutputs();
        if (prior == null || prior.isEmpty()) {
            sb.append("（无，本阶段是流水线的第一个阶段）\n\n");
        } else {
            for (Map.Entry<StageCode, String> entry : prior.entrySet()) {
                sb.append("## ").append(entry.getKey().getLabel()).append('\n');
                sb.append(entry.getValue()).append("\n\n");
            }
        }

        if (ctx.feedback() != null && !ctx.feedback().isBlank()) {
            sb.append("# 返工意见（第 ").append(ctx.attempt()).append(" 次返工，必须逐条落实）\n");
            sb.append(ctx.feedback()).append("\n\n");
        }

        sb.append("现在轮到你执行「").append(stage.getLabel()).append("」阶段（角色：")
                .append(stage.getRole()).append(" / ").append(stage.getRoleZh()).append("）。\n");
        sb.append("请严格按系统提示的要求产出本阶段文件，并严格遵守输出文件协议。\n");
        return sb.toString();
    }

    private String loadResource(String resource) {
        ClassPathResource res = new ClassPathResource(resource);
        try (InputStream in = res.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("无法加载 Prompt 资源: " + resource, e);
        }
    }

    private static String fallbackSummary(String raw) {
        String collapsed = raw.replaceAll("\\s+", " ").trim();
        if (collapsed.isEmpty()) {
            return "";
        }
        return collapsed.length() <= 300 ? collapsed : collapsed.substring(0, 300) + "...";
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    /** 供测试/子类读取配置 */
    protected LlmProperties llmProperties() {
        return llmProperties;
    }
}
