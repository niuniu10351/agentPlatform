package com.agentflow.llm;

import com.agentflow.config.LlmProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本地 Ollama 实现（/api/chat，非流式）。
 */
public class OllamaChatModel implements ChatModel {

    private final LlmProperties props;
    private final RestClient restClient;
    private final String endpoint;

    public OllamaChatModel(LlmProperties props) {
        this.props = props;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(Math.max(10, props.getTimeoutSeconds()) * 1000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
        String base = props.getBaseUrl() == null ? "" : props.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        this.endpoint = base.endsWith("/api/chat") ? base : base + "/api/chat";
    }

    @Override
    public String provider() {
        return "ollama";
    }

    @Override
    public String modelName() {
        return props.getModel();
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        String model = request.model() != null && !request.model().isBlank() ? request.model() : props.getModel();
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("temperature", request.temperature() != null ? request.temperature() : props.getTemperature());
        options.put("num_predict", request.maxTokens() != null ? request.maxTokens() : props.getMaxTokens());
        if (props.getNumCtx() != null && props.getNumCtx() > 0) {
            options.put("num_ctx", props.getNumCtx());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        if (props.getThink() != null) {
            body.put("think", props.getThink());
        }
        body.put("options", options);
        List<Map<String, String>> messages = new ArrayList<>();
        for (ChatMessage m : request.messages()) {
            messages.add(Map.of("role", m.role(), "content", m.content()));
        }
        body.put("messages", messages);

        JsonNode root;
        try {
            root = restClient.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw new LlmException("Ollama 调用失败 HTTP " + e.getStatusCode().value() + ": " + e.getResponseBodyAsString(), e);
        } catch (ResourceAccessException e) {
            throw new LlmException("Ollama 服务不可达（" + endpoint + "），请确认本地已启动 ollama serve", e);
        }
        if (root == null) {
            throw new LlmException("Ollama 返回为空");
        }
        String content = root.path("message").path("content").asText("");
        if (content.isBlank()) {
            String thinking = root.path("message").path("thinking").asText("");
            String hint = thinking.isBlank() ? ""
                    : "（模型输出被思考内容占满，可在配置中设置 agentflow.llm.think=false 关闭思考）";
            throw new LlmException("Ollama 返回内容为空" + hint + ": " + root.path("error").asText(""));
        }
        return new ChatResponse(
                content,
                root.path("model").asText(model),
                root.path("prompt_eval_count").asInt(0),
                root.path("eval_count").asInt(0),
                root.path("done_reason").asText("stop"));
    }
}
