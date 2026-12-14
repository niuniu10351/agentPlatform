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
 * Anthropic Claude Messages API 实现（/v1/messages）。
 */
public class AnthropicChatModel implements ChatModel {

    private final LlmProperties props;
    private final RestClient restClient;
    private final String endpoint;

    public AnthropicChatModel(LlmProperties props) {
        this.props = props;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(15_000);
        factory.setReadTimeout(Math.max(10, props.getTimeoutSeconds()) * 1000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
        String base = props.getBaseUrl() == null ? "" : props.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        this.endpoint = base.endsWith("/v1/messages") ? base : base + "/v1/messages";
    }

    @Override
    public String provider() {
        return "anthropic";
    }

    @Override
    public String modelName() {
        return props.getModel();
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        if (props.getApiKey() == null || props.getApiKey().isBlank()) {
            throw new LlmException("未配置 Anthropic API Key：请设置环境变量 AGENTFLOW_LLM_API_KEY");
        }
        String model = request.model() != null && !request.model().isBlank() ? request.model() : props.getModel();

        StringBuilder system = new StringBuilder();
        List<Map<String, String>> messages = new ArrayList<>();
        for (ChatMessage m : request.messages()) {
            if ("system".equalsIgnoreCase(m.role())) {
                if (system.length() > 0) {
                    system.append("\n\n");
                }
                system.append(m.content());
            } else {
                messages.add(Map.of("role", m.role(), "content", m.content()));
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("max_tokens", request.maxTokens() != null ? request.maxTokens() : props.getMaxTokens());
        body.put("temperature", request.temperature() != null ? request.temperature() : props.getTemperature());
        if (system.length() > 0) {
            body.put("system", system.toString());
        }
        body.put("messages", messages);

        JsonNode root;
        try {
            root = restClient.post()
                    .uri(endpoint)
                    .header("x-api-key", props.getApiKey().trim())
                    .header("anthropic-version", props.getAnthropicVersion())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw new LlmException("Anthropic 调用失败 HTTP " + e.getStatusCode().value() + ": " + e.getResponseBodyAsString(), e);
        } catch (ResourceAccessException e) {
            throw new LlmException("Anthropic 服务不可达（" + endpoint + "）: " + e.getMessage(), e);
        }
        if (root == null) {
            throw new LlmException("Anthropic 返回为空");
        }
        StringBuilder content = new StringBuilder();
        for (JsonNode block : root.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                content.append(block.path("text").asText(""));
            }
        }
        if (content.length() == 0) {
            throw new LlmException("Anthropic 返回内容为空: " + root.path("stop_reason").asText(""));
        }
        JsonNode usage = root.path("usage");
        return new ChatResponse(content.toString(),
                root.path("model").asText(model),
                usage.path("input_tokens").asInt(0),
                usage.path("output_tokens").asInt(0),
                root.path("stop_reason").asText("end_turn"));
    }
}
