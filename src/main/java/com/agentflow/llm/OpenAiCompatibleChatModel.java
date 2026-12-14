package com.agentflow.llm;

import com.agentflow.config.LlmProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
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
 * OpenAI 兼容协议实现（/chat/completions），覆盖 OpenAI、DeepSeek、通义千问、智谱、Kimi 以及任意内网网关。
 */
public class OpenAiCompatibleChatModel implements ChatModel {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleChatModel.class);

    private final LlmProperties props;
    private final RestClient restClient;
    private final String endpoint;

    public OpenAiCompatibleChatModel(LlmProperties props) {
        this.props = props;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(15_000);
        factory.setReadTimeout(Math.max(10, props.getTimeoutSeconds()) * 1000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
        this.endpoint = resolveEndpoint(props.getBaseUrl());
    }

    static String resolveEndpoint(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith("/chat/completions")) {
            return base;
        }
        return base + "/chat/completions";
    }

    @Override
    public String provider() {
        return props.getProvider() == null ? "openai" : props.getProvider();
    }

    @Override
    public String modelName() {
        return props.getModel();
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        if (props.getApiKey() == null || props.getApiKey().isBlank()) {
            throw new LlmException("未配置 LLM API Key：请设置环境变量 AGENTFLOW_LLM_API_KEY，或把 agentflow.llm.provider 改为 mock");
        }
        String model = request.model() != null && !request.model().isBlank() ? request.model() : props.getModel();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", request.temperature() != null ? request.temperature() : props.getTemperature());
        body.put("max_tokens", request.maxTokens() != null ? request.maxTokens() : props.getMaxTokens());
        body.put("stream", false);
        List<Map<String, String>> messages = new ArrayList<>();
        for (ChatMessage m : request.messages()) {
            messages.add(Map.of("role", m.role(), "content", m.content()));
        }
        body.put("messages", messages);

        long start = System.currentTimeMillis();
        JsonNode root;
        try {
            root = restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + props.getApiKey().trim())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            String resp = e.getResponseBodyAsString();
            throw new LlmException("模型调用失败 HTTP " + e.getStatusCode().value() + ": " + snippet(resp, 500), e);
        } catch (ResourceAccessException e) {
            throw new LlmException("模型服务不可达（" + endpoint + "）: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new LlmException("模型调用异常: " + e.getMessage(), e);
        }
        if (root == null) {
            throw new LlmException("模型返回为空");
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new LlmException("模型返回格式异常: " + snippet(root.toString(), 500));
        }
        JsonNode choice = choices.get(0);
        String content = choice.path("message").path("content").asText("");
        if (content == null || content.isBlank()) {
            String refusal = choice.path("message").path("refusal").asText("");
            throw new LlmException("模型返回内容为空" + (refusal.isBlank() ? "" : "（refusal: " + refusal + "）")
                    + "，finish_reason=" + choice.path("finish_reason").asText("unknown"));
        }
        JsonNode usage = root.path("usage");
        log.debug("LLM call provider={} model={} elapsed={}ms", provider(), model, System.currentTimeMillis() - start);
        return new ChatResponse(
                content,
                root.path("model").asText(model),
                usage.path("prompt_tokens").asInt(0),
                usage.path("completion_tokens").asInt(0),
                choice.path("finish_reason").asText("stop"));
    }

    private static String snippet(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
